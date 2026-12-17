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
import com.raven.app.core.model.ReadingSessionKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.isPositionalNovelChapterId
import com.raven.app.core.model.novelChapterAddressMatches
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.suspendRunCatching
import com.raven.app.feature.reader.NOVEL_SESSION_FLUSH_INTERVAL_MS
import com.raven.app.feature.reader.ReadingSessionRecorder
import com.raven.app.feature.reader.readerWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NovelReaderViewModel(
    internal val route: RavenRoute.NovelReader,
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
    internal val work = siteRegistry.get(siteId).readerWork(viewModelScope, route.novelUrl.ifBlank { route.chapterUrl }, dispatchers)
    private var chapterJob: Job? = null
    private var requestedChapterId: String? = null
    private var requestedChapterUrl: String = ""
    private fun isPrivateReading() = preferencesRepository.privacy.isIncognitoForSite(siteId)

    internal val _uiState = MutableStateFlow(NovelReaderUiState(novelTitle = route.novelTitle, coverUrl = route.coverUrl))
    val uiState: StateFlow<NovelReaderUiState> = _uiState.asStateFlow()

    internal val displayDelegate = NovelReaderDisplayDelegate(
        scope = viewModelScope, preferencesRepository = preferencesRepository, applyState = ::applyState,
    )

    internal val annotationDelegate = NovelAnnotationDelegate(
        scope = viewModelScope, dispatchers = dispatchers, repository = annotationRepository,
        siteId = siteId, mediaId = route.mediaId, state = { _uiState.value }, update = ::applyState,
        loadChapter = { url, id -> loadChapter(url, chapterIdHint = id) },
    )

    internal val sessionRecorder = ReadingSessionRecorder(
        scope = viewModelScope, repository = sessionRepository, siteId = siteId,
        mediaKind = ReadingSessionKind.NOVEL, mediaId = { route.mediaId },
        mediaTitle = { _uiState.value.novelTitle.ifBlank { route.novelTitle } },
        flushIntervalMs = NOVEL_SESSION_FLUSH_INTERVAL_MS,
    )

    override fun onCleared() {
        sessionRecorder.stop()
    }

    internal fun openAdjacentChapter(step: Int): Boolean {
        val current = _uiState.value.content ?: return false
        val chapters = _uiState.value.volumes.flatMap { it.chapters }
        val index = chapters.indexOfFirst { it.id == current.chapterId || it.url == current.url }
        val target = chapters.getOrNull(index + step)
        val fallbackUrl = if (step < 0) current.prevChapterUrl else current.nextChapterUrl
        val url = target?.url ?: fallbackUrl ?: return false
        loadChapter(url, chapterIdHint = target?.id)
        return true
    }

    private fun syncBrightness(typography: NovelTypographySettings) {
        val fraction = NovelTypographySettings.brightnessFraction(typography.brightnessPercent)
        if (_uiState.value.brightnessFraction != fraction) {
            _uiState.update { it.copy(brightnessFraction = fraction) }
        }
    }

    internal val progressDelegate = NovelReaderProgressDelegate(
        scope = viewModelScope, dispatchers = dispatchers, historyRepository = historyRepository,
        novelChapterCache = novelChapterCache, siteId = siteId, route = route, isPrivate = ::isPrivateReading,
        state = { _uiState.value }, update = ::applyState,
    )

    private val prefetch = NovelPrefetch(
        scope = viewModelScope, dispatchers = dispatchers, siteRegistry = siteRegistry,
        siteId = siteId, cache = novelChapterCache, state = { _uiState.value }, update = ::applyState,
        sourceProvider = ::resolveNovelSource, isPrivate = ::isPrivateReading,
    )

    internal val volumeDelegate = NovelVolumeDelegate(
        scope = viewModelScope, dispatchers = dispatchers, siteId = siteId, siteRegistry = siteRegistry,
        state = { _uiState.value }, update = ::applyState,
    )

    internal val typographyDelegate = NovelTypographyDelegate(
        scope = viewModelScope, siteId = siteId, mediaId = route.mediaId,
        preferencesRepository = preferencesRepository, novelPreferences = novelPreferences,
        state = { _uiState.value }, applyState = ::applyState, onResolved = ::syncBrightness,
    )

    internal val searchDelegate = NovelSearchDelegate(
        scope = viewModelScope, dispatchers = dispatchers, novelChapterCache = novelChapterCache,
        siteId = siteId, mediaId = route.mediaId, state = { _uiState.value }, update = ::applyState,
        loadChapter = { url, id -> loadChapter(url, chapterIdHint = id) },
    )

    /**
     * Runs last on purpose: property initialisers execute in declaration order, so `init` must sit
     * after every delegate it touches (notably [typographyDelegate]).
     */
    init {
        observeTypography()
        displayDelegate.observe()
        annotationDelegate.observe()
        refreshCacheState()
        loadCatalog()
        loadChapter(route.chapterUrl, chapterIdHint = route.chapterId)
    }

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
        if (route.offlineOnly) return
        viewModelScope.launch {
            suspendRunCatching {
                val source = resolveNovelSource() ?: return@suspendRunCatching
                val detail = withContext(dispatchers.io) { source.loadNovelDetail(route.novelUrl) }
                _uiState.update {
                    it.copy(
                        volumes = detail.volumes,
                        novelTitle = it.novelTitle.ifBlank { detail.item.title },
                        coverUrl = it.coverUrl.ifBlank { detail.item.coverUrl },
                    )
                }
                upgradeDefinitiveMissingChapter()
                ensureActiveVolumeLoaded()
            }.onFailure { err -> RavenLog.d("NovelReaderVM", "Catalog prefetch failed: ${err.message}") }
        }
    }

    private fun ensureActiveVolumeLoaded() =
        volumeDelegate.ensureActiveLoaded(_uiState.value.content?.chapterId, route)

    /** Only a catalog with every volume expanded is definitive enough to report a missing chapter. */
    private fun upgradeDefinitiveMissingChapter() {
        val current = _uiState.value
        if (current.content != null || current.isLoading || current.chapterMissing || current.errorMessage == null) return
        val volumes = current.volumes
        if (volumes.isEmpty()) return
        val chapterId = requestedChapterId
        val chapterUrl = requestedChapterUrl
        if (chapterId == null && chapterUrl.isBlank()) return
        // A fully expanded catalog is definitive; otherwise only the requested volume is, which keeps
        // lazy Copynovel catalogs useful without turning unexpanded volumes into false misses.
        val scope = if (volumes.all { it.chapters.isNotEmpty() }) {
            volumes.flatMap { it.chapters }
        } else {
            val index = resolveVolumeIndexForChapter(volumes, chapterId)
            volumes.getOrNull(index)?.chapters?.takeIf { it.isNotEmpty() } ?: return
        }
        val present = scope.any {
            novelChapterAddressMatches(chapterId, it.id) || (chapterUrl.isNotBlank() && it.url == chapterUrl)
        }
        if (!present) {
            _uiState.update { it.copy(chapterMissing = true, errorMessage = NOVEL_CHAPTER_MISSING_MESSAGE) }
        }
    }

    internal fun loadChapter(chapterUrl: String, chapterIdHint: String? = null, forceNetwork: Boolean = false) {
        chapterJob?.cancel()
        prefetch.cancel()
        // Only a stored chapter identity is authoritative. Copynovel also addresses positions
        // ("<volume>-last") whose resolved chapter id intentionally differs, so those never compare.
        val identityHint = chapterIdHint?.takeIf(String::isNotBlank)
            ?: route.chapterId.takeIf { it.isNotBlank() && chapterUrl == route.chapterUrl }
        val expectedId = identityHint?.takeIf { !isPositionalNovelChapterId(it) }
        val cacheId = expectedId ?: resolveNovelChapterIdFromUrl(chapterUrl)
        requestedChapterId = expectedId
        requestedChapterUrl = chapterUrl.takeIf { expectedId != null || identityHint == null }.orEmpty()
        chapterJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, chapterMissing = false) }
            try {
                val privateAtStart = preferencesRepository.privacy.isIncognitoForSiteAsync(siteId.value)
                val cached = if (!forceNetwork && cacheId != null) {
                    withContext(dispatchers.io) { novelChapterCache.readChapter(siteId, route.mediaId, cacheId) }
                } else null
                val content = cached ?: if (route.offlineOnly) {
                    error("该章节尚未离线缓存")
                } else {
                    withContext(dispatchers.io) {
                        val source = resolveNovelSource() ?: error("站点 ${siteId.value} 不支持轻小说读取")
                        source.loadChapterContent(chapterUrl)
                    }
                }
                ensureActive()
                if (expectedId != null && !novelChapterAddressMatches(expectedId, content.chapterId)) {
                    _uiState.update {
                        it.copy(
                            isLoading = false, content = null, chapterMissing = true,
                            errorMessage = NOVEL_CHAPTER_MISSING_MESSAGE,
                        )
                    }
                    return@launch
                }
                if (cached == null && !privateAtStart && !isPrivateReading()) {
                    withContext(dispatchers.io) { novelChapterCache.writeChapter(content) }
                }
                val savedProgress = withContext(dispatchers.io) {
                    novelChapterCache.readProgressMap(siteId, route.mediaId)[content.chapterId]
                }
                ensureActive()
                val searchHit = _uiState.value.search.activeHit?.takeIf { it.chapterId == content.chapterId }
                val startBlock = searchHit?.blockIndex ?: savedProgress?.blockIndex ?: 0
                val startPercent = savedProgress?.percent ?: 0
                _uiState.update {
                    it.copy(
                        isLoading = false, content = content, initialBlockIndex = startBlock,
                        readingPercent = startPercent, chapterMissing = false,
                        cachedChapterIds = if (privateAtStart || isPrivateReading()) it.cachedChapterIds
                        else it.cachedChapterIds + content.chapterId,
                        highlightBlockIndex = searchHit?.blockIndex,
                    )
                }
                ensureActiveVolumeLoaded()
                progressDelegate.persistInitial(content, startPercent, startBlock, privateAtStart)
                if (!privateAtStart && !route.offlineOnly) prefetch.prefetchNext(content)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                ensureActive()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        chapterMissing = false,
                        errorMessage = error.message?.takeIf(String::isNotBlank) ?: "章节加载失败",
                    )
                }
                upgradeDefinitiveMissingChapter()
            }
        }
    }

    // ---- In-book search & export (delegated) ----

}
