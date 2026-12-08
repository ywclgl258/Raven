package com.raven.app.feature.reader.novel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.NovelAnnotationRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    private val novelPreferences: com.raven.app.core.database.repository.NovelPreferencesRepository? = null,
    private val annotationRepository: NovelAnnotationRepository? = null,
    private val sessionRepository: ReadingSessionRepository? = null,
    private val localLibraryImporter: com.raven.app.core.media.storage.LocalLibraryImporter? = null,
    private val localNovelStore: com.raven.app.core.media.storage.LocalNovelStore? = null,
) : ViewModel() {
    private val siteId = SiteId.of(route.siteId)
    private val _uiState = MutableStateFlow(NovelReaderUiState(novelTitle = route.novelTitle, coverUrl = route.coverUrl))
    val uiState: StateFlow<NovelReaderUiState> = _uiState.asStateFlow()

    private val displayDelegate = NovelReaderDisplayDelegate(
        scope = viewModelScope, preferencesRepository = preferencesRepository, applyState = ::applyState,
    )

    internal val annotationDelegate = NovelAnnotationDelegate(
        scope = viewModelScope, dispatchers = dispatchers, repository = annotationRepository,
        siteId = siteId, mediaId = route.mediaId, state = { _uiState.value }, update = ::applyState,
        loadChapter = { url, id -> loadChapter(url, chapterIdHint = id) },
    )

    internal val sessionRecorder = NovelReadingSessionRecorder(
        scope = viewModelScope, repository = sessionRepository, siteId = siteId, mediaId = route.mediaId,
        mediaTitle = { _uiState.value.novelTitle.ifBlank { route.novelTitle } },
    )

    init {
        observeTypography()
        displayDelegate.observe()
        annotationDelegate.observe()
        refreshCacheState()
        loadCatalog()
        loadChapter(route.chapterUrl, chapterIdHint = route.chapterId)
    }

    override fun onCleared() {
        sessionRecorder.stop()
        super.onCleared()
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

    fun toggleAutoScroll() = _uiState.update { it.copy(autoScrollEnabled = !it.autoScrollEnabled) }

    fun onTouchPausesAutoScroll() {
        if (_uiState.value.autoScrollEnabled) _uiState.update { it.copy(autoScrollEnabled = false) }
    }

    private fun syncBrightness(typography: NovelTypographySettings) {
        val fraction = NovelTypographySettings.brightnessFraction(typography.brightnessPercent)
        if (_uiState.value.brightnessFraction != fraction) {
            _uiState.update { it.copy(brightnessFraction = fraction) }
        }
    }

    fun toggleChrome() = _uiState.update { it.copy(showChrome = !it.showChrome) }
    fun setTocSheetVisible(visible: Boolean) = _uiState.update { it.copy(showTocSheet = visible) }
    fun setSettingsSheetVisible(visible: Boolean) = _uiState.update { it.copy(showSettingsSheet = visible) }
    fun selectSettingsTab(tab: Int) = _uiState.update { it.copy(activeSettingsTab = tab.coerceIn(0, 3)) }
    fun toggleTocOrder() = _uiState.update { it.copy(isTocReversed = !it.isTocReversed) }

    fun updateTypography(transform: (NovelTypographySettings) -> NovelTypographySettings) =
        typographyDelegate.update(transform)

    fun updateFontFamily(family: NovelFontFamily) = displayDelegate.updateFontFamily(family)

    fun updatePageAnimation(animation: NovelPageAnimation) = displayDelegate.updatePageAnimation(animation)

    fun reportReadingPosition(blockIndex: Int, percent: Int) =
        progressDelegate.report(blockIndex, percent)

    internal fun flushProgress() = progressDelegate.flush()

    private val progressDelegate = NovelReaderProgressDelegate(
        scope = viewModelScope, dispatchers = dispatchers, historyRepository = historyRepository,
        novelChapterCache = novelChapterCache, siteId = siteId, route = route,
        state = { _uiState.value }, update = ::applyState,
    )

    private val prefetch = NovelPrefetch(
        scope = viewModelScope, dispatchers = dispatchers, siteRegistry = siteRegistry,
        siteId = siteId, cache = novelChapterCache, state = { _uiState.value }, update = ::applyState,
        sourceProvider = ::resolveNovelSource,
    )

    private val volumeDelegate = NovelVolumeDelegate(
        scope = viewModelScope, dispatchers = dispatchers, siteId = siteId, siteRegistry = siteRegistry,
        state = { _uiState.value }, update = ::applyState,
    )

    private val typographyDelegate = NovelTypographyDelegate(
        scope = viewModelScope, siteId = siteId, mediaId = route.mediaId,
        preferencesRepository = preferencesRepository, novelPreferences = novelPreferences,
        state = { _uiState.value }, applyState = ::applyState, onResolved = ::syncBrightness,
    )

    private val searchDelegate = NovelSearchDelegate(
        scope = viewModelScope, dispatchers = dispatchers, novelChapterCache = novelChapterCache,
        siteId = siteId, mediaId = route.mediaId, state = { _uiState.value }, update = ::applyState,
        loadChapter = { url, id -> loadChapter(url, chapterIdHint = id) },
    )

    private fun applyState(transform: (NovelReaderUiState) -> NovelReaderUiState) {
        _uiState.update(transform)
    }

    private fun observeTypography() = typographyDelegate.observe()

    private fun refreshCacheState() {
        viewModelScope.launch {
            val (cached, progress) = withContext(dispatchers.io) {
                novelChapterCache.cachedChapterIds(siteId, route.mediaId) to
                    novelChapterCache.readProgressMap(siteId, route.mediaId)
            }
            _uiState.update { it.copy(cachedChapterIds = cached, chapterProgress = progress) }
        }
    }

    /** Resolves the novel source: local EPUB/TXT books come from the local library, not a site. */
    private fun resolveNovelSource(): com.raven.app.core.sitespi.NovelSource? =
        if (siteId.isLocal) localNovelStore?.asSource(route.mediaId) ?: localLibraryImporter?.localNovelSource(route.mediaId)
        else siteRegistry.require(siteId).novelSource

    private fun loadCatalog() {
        viewModelScope.launch {
            runCatching {
                val source = resolveNovelSource() ?: return@runCatching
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

    fun ensureVolumeLoaded(volumeIndex: Int) = volumeDelegate.ensureLoaded(volumeIndex)

    private fun ensureActiveVolumeLoaded() =
        volumeDelegate.ensureActiveLoaded(_uiState.value.content?.chapterId, route)

    fun openChapterAt(chapterUrl: String, chapterId: String, blockIndex: Int) {
        _uiState.update { it.copy(showTocSheet = false, initialBlockIndex = blockIndex) }
        loadChapter(chapterUrl, chapterIdHint = chapterId)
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
                    val source = resolveNovelSource() ?: error("站点 ${siteId.value} 不支持轻小说读取")
                    source.loadChapterContent(chapterUrl).also { novelChapterCache.writeChapter(it) }
                }
                val savedProgress = withContext(dispatchers.io) {
                    novelChapterCache.readProgressMap(siteId, route.mediaId)[content.chapterId]
                }
                val searchHit = _uiState.value.search.activeHit?.takeIf { it.chapterId == content.chapterId }
                val startBlock = searchHit?.blockIndex ?: savedProgress?.blockIndex ?: 0
                val startPercent = savedProgress?.percent ?: 0
                _uiState.update {
                    it.copy(
                        isLoading = false, content = content, initialBlockIndex = startBlock,
                        readingPercent = startPercent, cachedChapterIds = it.cachedChapterIds + content.chapterId,
                        highlightBlockIndex = searchHit?.blockIndex,
                    )
                }
                ensureActiveVolumeLoaded()
                progressDelegate.persistInitial(content, startPercent, startBlock)
                prefetch.prefetchNext(content)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                _uiState.update { it.copy(isLoading = false, errorMessage = error.message?.takeIf(String::isNotBlank) ?: "章节加载失败") }
            }
        }
    }

    // ---- In-book search & export (delegated) ----

    fun openSearch() = searchDelegate.open()
    fun closeSearch() = searchDelegate.close()
    fun setSearchQuery(query: String) = searchDelegate.setQuery(query)
    fun jumpToHit(hit: NovelSearchHit) = searchDelegate.jumpTo(hit)
    suspend fun buildTxtExport(): String? =
        searchDelegate.buildTxtExport(_uiState.value.novelTitle.ifBlank { route.novelTitle })
}
