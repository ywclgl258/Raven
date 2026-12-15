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
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.NovelSource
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
    val supportsTagAndAuthorBrowse: Boolean = false,
    val resumeChapter: NovelChapterRef? = null,
    val cachedChapterIds: Set<String> = emptySet(),
    val chapterProgress: Map<String, NovelChapterProgress> = emptyMap(),
    val loadingVolumeIds: Set<String> = emptySet(),
    val volumeErrors: Map<String, String> = emptyMap(),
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
    internal val dispatchers: AppDispatchers,
    private val downloadCoordinator: com.raven.app.core.media.download.DownloadCoordinator? = null,
    private val localLibraryImporter: com.raven.app.core.media.storage.LocalLibraryImporter? = null,
    private val localNovelStore: com.raven.app.core.media.storage.LocalNovelStore? = null,
) : ViewModel() {
    private fun localNovelSource(): com.raven.app.core.sitespi.NovelSource? =
        localNovelStore?.asSource(route.mediaId) ?: localLibraryImporter?.localNovelSource(route.mediaId)

    private val siteId = SiteId.of(route.siteId)
    internal val _uiState = MutableStateFlow(NovelDetailUiState())
    val uiState: StateFlow<NovelDetailUiState> = _uiState.asStateFlow()
    internal var cacheJob: Job? = null
    private val volumeLoadJobs = mutableMapOf<String, Job>()
    private var latestHistoryChapterId: String? = null
    private var latestHistoryUrl: String? = null

    init {
        load()
        observeFavorite()
        observeProgress()
        showNotice(route.notice)
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, volumeErrors = emptyMap()) }
            try {
                val plugin = if (siteId.isLocal) null else siteRegistry.require(siteId)
                val source = if (siteId.isLocal) {
                    localNovelSource() ?: error("本地小说不存在，请重新导入")
                } else {
                    plugin?.novelSource ?: error("站点 ${siteId.value} 不支持轻小说读取")
                }
                val canBrowse = plugin != null &&
                    (plugin.searchSource != null || plugin.descriptor.hasCapability(SiteCapability.SEARCH))
                val detail = withContext(dispatchers.io) { source.loadNovelDetail(route.url) }
                _uiState.update { state ->
                    state.copy(
                        isLoading = false, detail = detail, supportsTagAndAuthorBrowse = canBrowse,
                        resumeChapter = detail.findResumeChapter(latestHistoryChapterId, latestHistoryUrl)
                            ?: state.resumeChapter ?: detail.allChapters.firstOrNull(),
                    )
                }
                refreshLocalState()
                val targetVolIdx = resolveVolumeIndexForChapter(detail.volumes, latestHistoryChapterId)
                if (targetVolIdx >= 0) ensureVolumeLoaded(targetVolIdx)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = error.message?.takeIf(String::isNotBlank) ?: "轻小说详情加载失败")
                }
            }
        }
    }

    fun ensureVolumeLoaded(volumeIndex: Int) {
        val volume = _uiState.value.detail?.volumes?.getOrNull(volumeIndex) ?: return
        if (!volume.lazyChapters || volume.chapters.isNotEmpty() || volume.detailUrl.isBlank()) return
        val volKey = volume.id.ifBlank { volumeIndex.toString() }
        if (volumeLoadJobs[volKey]?.isActive == true) return
        _uiState.update { it.copy(loadingVolumeIds = it.loadingVolumeIds + volKey, volumeErrors = it.volumeErrors - volKey) }
        volumeLoadJobs[volKey] = viewModelScope.launch {
            try {
                val chapters = withContext(dispatchers.io) { fetchLazyVolumeChapters(siteRegistry, siteId, volume) }
                _uiState.update { state ->
                    val cur = state.detail ?: return@update state
                    val updated = cur.copy(volumes = cur.volumes.withLoadedVolumeChapters(volumeIndex, chapters))
                    state.copy(
                        detail = updated,
                        resumeChapter = updated.findResumeChapter(latestHistoryChapterId, latestHistoryUrl)
                            ?: state.resumeChapter ?: updated.allChapters.firstOrNull(),
                        loadingVolumeIds = state.loadingVolumeIds - volKey,
                    )
                }
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(loadingVolumeIds = it.loadingVolumeIds - volKey) }
                throw ce
            } catch (error: Throwable) {
                val msg = error.message?.takeIf(String::isNotBlank) ?: "分卷目录加载失败"
                _uiState.update { it.copy(loadingVolumeIds = it.loadingVolumeIds - volKey, volumeErrors = it.volumeErrors + (volKey to msg)) }
            }
        }
    }

    fun refreshLocalState() {
        viewModelScope.launch {
            val (cached, progress) = withContext(dispatchers.io) {
                novelChapterCache.cachedChapterIds(siteId, route.mediaId) to novelChapterCache.readProgressMap(siteId, route.mediaId)
            }
            _uiState.update { it.copy(cachedChapterIds = cached, chapterProgress = progress) }
        }
    }

    fun toggleOrder() = _uiState.update { it.copy(isOrderReversed = !it.isOrderReversed) }
    fun cacheVolume(volumeIndex: Int) = cacheIndices(listOf(volumeIndex))
    fun cacheAll() {
        val count = _uiState.value.detail?.volumes?.size ?: return
        cacheIndices((0 until count).toList())
    }

    private fun cacheIndices(volumeIndices: List<Int>) {
        cacheJob?.cancel()
        cacheJob = viewModelScope.launch {
            val source = runCatching {
                if (siteId.isLocal) localNovelSource()
                else siteRegistry.require(siteId).novelSource
            }.getOrNull() ?: return@launch
            try {
                val pending = resolveChaptersForCache(source, volumeIndices).filter { it.id !in _uiState.value.cachedChapterIds }
                if (pending.isEmpty()) {
                    _uiState.update { it.copy(actionMessage = "所选章节已全部缓存") }
                    return@launch
                }
                // Local EPUB/TXT books are already fully on disk; nothing to download.
                val coordinator = downloadCoordinator?.takeIf { !siteId.isLocal }
                if (coordinator != null) {
                    val item = _uiState.value.detail?.item
                    if (item != null) {
                        withContext(dispatchers.io) {
                            enqueueNovelDownload(coordinator, siteId, route.mediaId, item.title, item.coverUrl, pending)
                        }
                    }
                    _uiState.update { it.copy(cachingLabel = null, actionMessage = "已加入离线下载 ${pending.size} 章，可在「资料库 · 下载」查看进度") }
                    return@launch
                }
                var successCount = 0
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
                _uiState.update { it.copy(cachingLabel = null, actionMessage = "已完成缓存 $successCount/${pending.size} 章") }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                _uiState.update { it.copy(cachingLabel = null, actionMessage = error.message?.takeIf(String::isNotBlank) ?: "缓存失败") }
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

    fun clearMessage() = _uiState.update { it.copy(actionMessage = null) }

    /**
     * Re-show a navigation-supplied notice. A single-top NovelDetail destination keeps its
     * ViewModel, so a newly requested notice must be pushed in instead of only seeding [init].
     */
    fun showNotice(notice: String) {
        val message = notice.takeIf(String::isNotBlank) ?: return
        _uiState.update { it.copy(actionMessage = message) }
    }
    fun toggleFavorite() {
        val detail = _uiState.value.detail ?: return
        viewModelScope.launch {
            val item = FavoriteItem(
                siteId = siteId, targetId = detail.item.id, kind = FavoriteKind.NOVEL,
                title = detail.item.title, url = detail.item.url, coverUrl = detail.item.coverUrl,
                addedAt = System.currentTimeMillis(),
            )
            withContext(dispatchers.io) { favoriteRepository.toggle(item) }
        }
    }

    private fun observeFavorite() = viewModelScope.launch {
        favoriteRepository.observeIsFavorite(siteId, FavoriteKind.NOVEL, route.mediaId)
            .collectLatest { fav -> _uiState.update { it.copy(isFavorite = fav) } }
    }

    private fun observeProgress() {
        viewModelScope.launch {
            historyRepository.observeReadingHistory().collectLatest { entries ->
                val latest = entries.firstOrNull { it.siteId == siteId && (it.seriesId == route.mediaId || it.mediaId == route.mediaId) }
                latestHistoryChapterId = latest?.mediaId?.substringAfter(':', "")
                latestHistoryUrl = latest?.url
                val detail = _uiState.value.detail ?: return@collectLatest
                detail.findResumeChapter(latestHistoryChapterId, latestHistoryUrl)?.let { matched ->
                    _uiState.update { it.copy(resumeChapter = matched) }
                }
            }
        }
    }
}
