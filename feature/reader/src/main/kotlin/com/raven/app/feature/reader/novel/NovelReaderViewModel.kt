package com.raven.app.feature.reader.novel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingProgress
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

class NovelReaderViewModel(
    private val route: RavenRoute.NovelReader,
    private val siteRegistry: SiteRegistry,
    private val historyRepository: HistoryRepository,
    private val preferencesRepository: PreferencesRepository,
    private val novelChapterCache: NovelChapterCache,
    private val dispatchers: AppDispatchers,
) : ViewModel() {
    private val siteId = SiteId.of(route.siteId)
    private val _uiState = MutableStateFlow(NovelReaderUiState(novelTitle = route.novelTitle, coverUrl = route.coverUrl))
    val uiState: StateFlow<NovelReaderUiState> = _uiState.asStateFlow()

    private var lastPersistedAtMs: Long = 0L
    private var lastPersistedPercent: Int = -1
    private var latestBlockIndex: Int = 0
    private var latestPercent: Int = 0
    private var prefetchJob: Job? = null
    private val volumeLoadJobs = mutableMapOf<String, Job>()

    init {
        observeTypography()
        refreshCacheState()
        loadCatalog()
        loadChapter(route.chapterUrl, chapterIdHint = route.chapterId)
    }

    fun reloadCurrent() {
        val current = _uiState.value.content
        loadChapter(current?.url ?: route.chapterUrl, chapterIdHint = current?.chapterId ?: route.chapterId, forceNetwork = true)
    }

    fun openChapter(chapter: NovelChapterRef) {
        _uiState.update { it.copy(showTocSheet = false) }
        loadChapter(chapter.url, chapterIdHint = chapter.id)
    }

    fun openPreviousChapter(): Boolean = openAdjacentChapter(step = -1)
    fun openNextChapter(): Boolean = openAdjacentChapter(step = 1)

    private fun openAdjacentChapter(step: Int): Boolean {
        val current = _uiState.value.content ?: return false
        val chapters = _uiState.value.volumes.flatMap { it.chapters }
        val index = chapters.indexOfFirst { it.id == current.chapterId || it.url == current.url }
        val target = chapters.getOrNull(index + step)
        val fallbackUrl = if (step < 0) current.prevChapterUrl else current.nextChapterUrl
        val url = target?.url ?: fallbackUrl ?: return false
        loadChapter(url, chapterIdHint = target?.id)
        return true
    }

    fun toggleChrome() = _uiState.update { it.copy(showChrome = !it.showChrome) }
    fun setTocSheetVisible(visible: Boolean) = _uiState.update { it.copy(showTocSheet = visible) }
    fun setSettingsSheetVisible(visible: Boolean) = _uiState.update { it.copy(showSettingsSheet = visible) }
    fun selectSettingsTab(tab: Int) = _uiState.update { it.copy(activeSettingsTab = tab.coerceIn(0, 3)) }
    fun toggleTocOrder() = _uiState.update { it.copy(isTocReversed = !it.isTocReversed) }

    fun updateTypography(transform: (NovelTypographySettings) -> NovelTypographySettings) {
        val next = transform(_uiState.value.typography).sanitized()
        _uiState.update { it.copy(typography = next) }
        viewModelScope.launch { preferencesRepository.setNovelTypography(next) }
    }

    fun reportReadingPosition(blockIndex: Int, percent: Int) {
        val clampedPercent = percent.coerceIn(0, 100)
        val clampedBlock = blockIndex.coerceAtLeast(0)
        latestBlockIndex = clampedBlock
        latestPercent = clampedPercent
        if (_uiState.value.readingPercent != clampedPercent) {
            _uiState.update { it.copy(readingPercent = clampedPercent) }
        }
        val content = _uiState.value.content ?: return
        val now = System.currentTimeMillis()
        if (kotlin.math.abs(clampedPercent - lastPersistedPercent) >= 2 || now - lastPersistedAtMs >= 1_500L) {
            lastPersistedPercent = clampedPercent
            lastPersistedAtMs = now
            persistProgressAsync(content, clampedPercent, clampedBlock)
        }
    }

    fun flushProgress() {
        val content = _uiState.value.content ?: return
        persistProgressAsync(content, latestPercent, latestBlockIndex)
    }

    private fun observeTypography() {
        viewModelScope.launch {
            preferencesRepository.settings.collectLatest { settings ->
                _uiState.update { it.copy(typography = settings.novelTypography) }
            }
        }
    }

    private fun refreshCacheState() {
        viewModelScope.launch {
            val (cached, progress) = withContext(dispatchers.io) {
                novelChapterCache.cachedChapterIds(siteId, route.mediaId) to
                    novelChapterCache.readProgressMap(siteId, route.mediaId)
            }
            _uiState.update { it.copy(cachedChapterIds = cached, chapterProgress = progress) }
        }
    }

    private fun loadCatalog() {
        viewModelScope.launch {
            runCatching {
                val source = siteRegistry.require(siteId).novelSource ?: return@runCatching
                val detail = withContext(dispatchers.io) { source.loadNovelDetail(route.novelUrl) }
                _uiState.update {
                    it.copy(
                        volumes = detail.volumes,
                        novelTitle = it.novelTitle.ifBlank { detail.item.title },
                        coverUrl = it.coverUrl.ifBlank { detail.item.coverUrl },
                    )
                }
                ensureActiveVolumeLoaded()
            }.onFailure { err -> RavenLog.d("NovelReaderVM", "Catalog prefetch failed: ${err.message}") }
        }
    }

    fun ensureVolumeLoaded(volumeIndex: Int) {
        val vol = _uiState.value.volumes.getOrNull(volumeIndex) ?: return
        if (!vol.lazyChapters || vol.chapters.isNotEmpty() || vol.detailUrl.isBlank()) return
        val key = vol.id.ifBlank { volumeIndex.toString() }
        if (volumeLoadJobs[key]?.isActive == true) return
        _uiState.update { it.copy(loadingVolumeIds = it.loadingVolumeIds + key, volumeErrors = it.volumeErrors - key) }
        volumeLoadJobs[key] = viewModelScope.launch {
            try {
                val chapters = withContext(dispatchers.io) { fetchLazyVolumeChapters(siteRegistry, siteId, vol) }
                _uiState.update { state ->
                    state.copy(volumes = state.volumes.withLoadedVolumeChapters(volumeIndex, chapters), loadingVolumeIds = state.loadingVolumeIds - key)
                }
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(loadingVolumeIds = it.loadingVolumeIds - key) }
                throw ce
            } catch (error: Throwable) {
                val msg = error.message?.takeIf(String::isNotBlank) ?: "分卷目录加载失败"
                _uiState.update { it.copy(loadingVolumeIds = it.loadingVolumeIds - key, volumeErrors = it.volumeErrors + (key to msg)) }
            }
        }
    }

    private fun ensureActiveVolumeLoaded() {
        val idx = resolveVolumeIndexForChapter(_uiState.value.volumes, _uiState.value.content?.chapterId ?: route.chapterId)
        if (idx >= 0) ensureVolumeLoaded(idx)
    }

    private fun loadChapter(chapterUrl: String, chapterIdHint: String? = null, forceNetwork: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val resolvedId = chapterIdHint?.takeIf(String::isNotBlank) ?: resolveNovelChapterIdFromUrl(chapterUrl)
                val cached = if (!forceNetwork && resolvedId != null) {
                    withContext(dispatchers.io) { novelChapterCache.readChapter(siteId, route.mediaId, resolvedId) }
                } else null
                val content = cached ?: withContext(dispatchers.io) {
                    val source = siteRegistry.require(siteId).novelSource ?: error("站点 ${siteId.value} 不支持轻小说读取")
                    source.loadChapterContent(chapterUrl).also { novelChapterCache.writeChapter(it) }
                }
                val savedProgress = withContext(dispatchers.io) {
                    novelChapterCache.readProgressMap(siteId, route.mediaId)[content.chapterId]
                }
                latestBlockIndex = savedProgress?.blockIndex ?: 0
                latestPercent = savedProgress?.percent ?: 0
                lastPersistedPercent = -1
                _uiState.update {
                    it.copy(
                        isLoading = false, content = content, initialBlockIndex = latestBlockIndex,
                        readingPercent = latestPercent, cachedChapterIds = it.cachedChapterIds + content.chapterId,
                    )
                }
                ensureActiveVolumeLoaded()
                persistProgressAsync(content, latestPercent, latestBlockIndex)
                prefetchNextChapter(content)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                _uiState.update { it.copy(isLoading = false, errorMessage = error.message?.takeIf(String::isNotBlank) ?: "章节加载失败") }
            }
        }
    }

    private fun prefetchNextChapter(current: NovelChapterContent) {
        val chapters = _uiState.value.volumes.flatMap { it.chapters }
        val index = chapters.indexOfFirst { it.id == current.chapterId || it.url == current.url }
        val nextRef = chapters.getOrNull(index + 1)
        val nextUrl = nextRef?.url ?: current.nextChapterUrl ?: return
        val nextId = nextRef?.id ?: resolveNovelChapterIdFromUrl(nextUrl)
        if (nextId != null && nextId in _uiState.value.cachedChapterIds) return
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch(dispatchers.io) {
            runCatching {
                val source = siteRegistry.require(siteId).novelSource ?: return@launch
                val loaded = source.loadChapterContent(nextUrl)
                novelChapterCache.writeChapter(loaded)
                _uiState.update { it.copy(cachedChapterIds = it.cachedChapterIds + loaded.chapterId) }
            }.onFailure { err -> RavenLog.d("NovelReaderVM", "Next chapter prefetch skipped: ${err.message}") }
        }
    }

    private fun persistProgressAsync(content: NovelChapterContent, percent: Int, blockIndex: Int) {
        viewModelScope.launch(dispatchers.io) {
            novelChapterCache.saveChapterProgress(siteId, route.mediaId, content.chapterId, percent, blockIndex)
            val allChapters = _uiState.value.volumes.flatMap { it.chapters }
            val index = allChapters.indexOfFirst { it.id == content.chapterId }.let { if (it >= 0) it + 1 else 1 }
            val total = allChapters.size.coerceAtLeast(index)
            historyRepository.saveReadingProgress(
                ReadingProgress(
                    siteId = siteId, mediaId = "${route.mediaId}:${content.chapterId}", url = content.url,
                    title = content.title, coverUrl = _uiState.value.coverUrl, kind = MediaKind.NOVEL,
                    currentPage = index, totalPages = total, updatedAt = System.currentTimeMillis(),
                    seriesId = route.mediaId, seriesTitle = _uiState.value.novelTitle.ifBlank { route.novelTitle }, seriesUrl = route.novelUrl,
                ),
            )
            _uiState.update { state ->
                val nextMap = state.chapterProgress.toMutableMap()
                nextMap[content.chapterId] = NovelChapterProgress(percent, blockIndex, System.currentTimeMillis())
                state.copy(chapterProgress = nextMap)
            }
        }
    }
}
