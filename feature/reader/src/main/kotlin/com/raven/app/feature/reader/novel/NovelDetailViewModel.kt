package com.raven.app.feature.reader.novel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class NovelDetailUiState(
    val isLoading: Boolean = true,
    val detail: NovelDetail? = null,
    val errorMessage: String? = null,
    val isFavorite: Boolean = false,
    val resumeChapter: NovelChapterRef? = null,
    val cachedChapterIds: Set<String> = emptySet(),
    val chapterProgress: Map<String, NovelChapterProgress> = emptyMap(),
    val isOrderReversed: Boolean = false,
    val cachingLabel: String? = null,
    val actionMessage: String? = null,
)

class NovelDetailViewModel(
    private val route: RavenRoute.NovelDetail,
    private val siteRegistry: SiteRegistry,
    private val favoriteRepository: FavoriteRepository,
    private val historyRepository: HistoryRepository,
    private val novelChapterCache: NovelChapterCache,
    private val dispatchers: AppDispatchers,
) : ViewModel() {
    private val siteId = SiteId.of(route.siteId)
    private val _uiState = MutableStateFlow(NovelDetailUiState())
    val uiState: StateFlow<NovelDetailUiState> = _uiState.asStateFlow()
    private var cacheJob: Job? = null

    init {
        load()
        observeFavorite()
        observeProgress()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val plugin = siteRegistry.require(siteId)
                val source = plugin.novelSource
                    ?: error("站点 ${siteId.value} 不支持轻小说读取")
                val detail = withContext(dispatchers.io) { source.loadNovelDetail(route.url) }
                _uiState.update { state ->
                    val resume = state.resumeChapter ?: detail.allChapters.firstOrNull()
                    state.copy(isLoading = false, detail = detail, resumeChapter = resume)
                }
                refreshLocalState()
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = error.message?.takeIf(String::isNotBlank) ?: "轻小说详情加载失败")
                }
            }
        }
    }

    fun refreshLocalState() {
        viewModelScope.launch {
            val (cached, progress) = withContext(dispatchers.io) {
                novelChapterCache.cachedChapterIds(siteId, route.mediaId) to
                    novelChapterCache.readProgressMap(siteId, route.mediaId)
            }
            _uiState.update { it.copy(cachedChapterIds = cached, chapterProgress = progress) }
        }
    }

    fun toggleOrder() {
        _uiState.update { it.copy(isOrderReversed = !it.isOrderReversed) }
    }

    fun cacheChapters(chapters: List<NovelChapterRef>) {
        if (chapters.isEmpty()) return
        cacheJob?.cancel()
        val pending = chapters.filter { it.id !in _uiState.value.cachedChapterIds }
        if (pending.isEmpty()) {
            _uiState.update { it.copy(actionMessage = "所选章节已全部缓存") }
            return
        }
        cacheJob = viewModelScope.launch {
            var successCount = 0
            val source = runCatching { siteRegistry.require(siteId).novelSource }.getOrNull() ?: return@launch
            try {
                pending.forEachIndexed { idx, chapter ->
                    _uiState.update { it.copy(cachingLabel = "正在缓存 ${idx + 1}/${pending.size}…") }
                    val content = withContext(dispatchers.io) {
                        runCatching { source.loadChapterContent(chapter.url) }
                            .onFailure { err -> RavenLog.w("NovelDetailVM", "Cache failed: ${chapter.id}", err) }
                            .getOrNull()
                    }
                    if (content != null) {
                        withContext(dispatchers.io) { novelChapterCache.writeChapter(content) }
                        successCount += 1
                        _uiState.update { it.copy(cachedChapterIds = it.cachedChapterIds + chapter.id) }
                    }
                }
                _uiState.update {
                    it.copy(cachingLabel = null, actionMessage = "已完成缓存 $successCount/${pending.size} 章")
                }
            } finally {
                _uiState.update { it.copy(cachingLabel = null) }
            }
        }
    }

    fun cancelCaching() {
        cacheJob?.cancel()
        cacheJob = null
        _uiState.update { it.copy(cachingLabel = null, actionMessage = "已停止缓存") }
    }

    fun clearCache() {
        cancelCaching()
        viewModelScope.launch {
            withContext(dispatchers.io) { novelChapterCache.clearNovelCache(siteId, route.mediaId) }
            _uiState.update { it.copy(cachedChapterIds = emptySet(), actionMessage = "已清理本书缓存") }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(actionMessage = null) }
    }

    fun toggleFavorite() {
        val detail = _uiState.value.detail ?: return
        viewModelScope.launch {
            val item = FavoriteItem(
                siteId = siteId,
                targetId = detail.item.id,
                kind = FavoriteKind.NOVEL,
                title = detail.item.title,
                url = detail.item.url,
                coverUrl = detail.item.coverUrl,
                addedAt = System.currentTimeMillis(),
            )
            withContext(dispatchers.io) { favoriteRepository.toggle(item) }
        }
    }

    private fun observeFavorite() {
        viewModelScope.launch {
            favoriteRepository.observeIsFavorite(siteId, FavoriteKind.NOVEL, route.mediaId)
                .collectLatest { fav -> _uiState.update { it.copy(isFavorite = fav) } }
        }
    }

    private fun observeProgress() {
        viewModelScope.launch {
            historyRepository.observeReadingHistory().collectLatest { entries ->
                val latest = entries.firstOrNull {
                    it.siteId == siteId && (it.seriesId == route.mediaId || it.mediaId == route.mediaId)
                }
                val chapters = _uiState.value.detail?.allChapters.orEmpty()
                val chapterId = latest?.mediaId?.substringAfter(':', "")
                val matched = chapters.firstOrNull { it.id == chapterId || it.url == latest?.url }
                if (matched != null) {
                    _uiState.update { it.copy(resumeChapter = matched) }
                }
            }
        }
    }
}
