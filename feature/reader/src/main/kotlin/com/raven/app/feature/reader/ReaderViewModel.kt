package com.raven.app.feature.reader

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.download.ActiveReaderSessions
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.media.reader.AutoWebtoonDetector
import com.raven.app.core.media.reader.ExportMode
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderColorFilter
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.random.Random

/** Active bottom sheet in [ReaderScreen]. */
enum class ReaderSheet {
    NONE,
    THUMBNAILS,
    BOOKMARKS,
    CHAPTERS,
    SETTINGS,
}

/** Active lightweight inline frosted panel above the bottom bar in [ReaderScreen]. */
enum class ReaderQuickPanel {
    NONE,
    MODE,
    BRIGHTNESS_AUTO_PAGE,
}

class ReaderViewModel internal constructor(
    private val route: RavenRoute.Reader,
    private val siteRegistry: SiteRegistry,
    private val pageLoader: ReaderPageLoader,
    private val serialChapterLoader: SerialChapterLoader = SiteRegistrySerialChapterLoader(siteRegistry),
    private val exportGateway: GalleryExportGateway,
    private val historyRepository: HistoryRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val preferencesRepository: PreferencesRepository,
    private val shelfRepository: ShelfRepository,
    private val playbackQueueStore: PlaybackQueueStore,
    private val dispatchers: AppDispatchers,
    private val persistenceScope: CoroutineScope? = null,
    private val random: Random = Random.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val resolveConcurrency: (Int) -> Int = { requested ->
        requested.coerceIn(1, ReaderBuffer.MAX_CONCURRENT_LOADS)
    },
    subscriptionRepository: SubscriptionRepository? = null,
    handoff: ReaderChapterHandoff = ReaderChapterHandoff(),
    private val recommendedOffscreenBudgetBytes: Long = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES,
    private val activeReaderSessions: ActiveReaderSessions? = null,
) : ViewModel() {

    internal constructor(
        route: RavenRoute.Reader,
        siteRegistry: SiteRegistry,
        galleryPageRepository: GalleryPageRepository,
        galleryExporter: GalleryExporter,
        historyRepository: HistoryRepository,
        bookmarkRepository: BookmarkRepository,
        preferencesRepository: PreferencesRepository,
        shelfRepository: ShelfRepository,
        playbackQueueStore: PlaybackQueueStore,
        dispatchers: AppDispatchers,
        applicationScope: CoroutineScope,
        subscriptionRepository: SubscriptionRepository,
        handoff: ReaderChapterHandoff,
        recommendedOffscreenBudgetBytes: Long = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES,
        activeReaderSessions: ActiveReaderSessions,
    ) : this(
        route = route,
        siteRegistry = siteRegistry,
        pageLoader = RepositoryReaderPageLoader(galleryPageRepository),
        exportGateway = MediaGalleryExportGateway(galleryExporter),
        historyRepository = historyRepository,
        bookmarkRepository = bookmarkRepository,
        preferencesRepository = preferencesRepository,
        shelfRepository = shelfRepository,
        playbackQueueStore = playbackQueueStore,
        dispatchers = dispatchers,
        persistenceScope = applicationScope,
        subscriptionRepository = subscriptionRepository,
        handoff = handoff,
        recommendedOffscreenBudgetBytes = recommendedOffscreenBudgetBytes,
        activeReaderSessions = activeReaderSessions,
        resolveConcurrency = { requested ->
            val targetSiteId = try {
                SiteId.of(route.siteId)
            } catch (_: Throwable) {
                SiteId.GLOBAL
            }
            galleryPageRepository.recommendedImageConcurrency(targetSiteId, requested)
        },
    )

    private val parsedSiteId: SiteId? = runCatching { SiteId.of(route.siteId) }.getOrNull()
    private val siteId: SiteId = parsedSiteId ?: SiteId.GLOBAL
    private val isInvalidSiteId: Boolean = parsedSiteId == null
    private val mediaId: String = route.mediaId
    private val url: String = route.url
    private val offlineOnly: Boolean = route.offlineOnly || siteId.isLocal

    private val plugin = if (isInvalidSiteId) null else siteRegistry.get(siteId)
    private val descriptor: SiteDescriptor? = plugin?.descriptor
    private val supportsOriginalImages: Boolean =
        descriptor?.hasCapability(SiteCapability.ORIGINAL_IMAGES) == true

    /**
     * Preserved across all reading mode switches, `preferOriginalImages` reloads, and
     * configuration changes so page placeholders never jump in height.
     */
    private val sharedAspectRatios: MutableMap<Int, Float> = ConcurrentHashMap()

    private val _uiState = MutableStateFlow(
        ReaderUiState(
            siteId = siteId,
            mediaId = mediaId,
            url = url,
            offlineOnly = offlineOnly,
            siteDisplayName = when {
                isInvalidSiteId -> route.siteId
                siteId.isLocal -> "本地导入"
                descriptor != null -> descriptor.displayName
                else -> siteId.value
            },
            supportsOriginalImages = supportsOriginalImages,
            supportsChallengeVerification = descriptor?.hasCapability(SiteCapability.CHALLENGE_VERIFICATION) == true,
            currentPage = route.startPage.coerceAtLeast(1),
            queueSession = if (isInvalidSiteId) null else playbackQueueStore.sessionFor(route.queueToken, siteId, mediaId),
        ),
    )
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    internal fun protectOpenDownloads(): () -> Unit = activeReaderSessions?.register {
        val state = uiState.value
        buildSet {
            add("${state.siteId}:${state.mediaId}")
            state.appendedChapters.forEach { add("${state.siteId}:${it.mediaId}") }
        }
    } ?: {}

    private val _events = MutableSharedFlow<ReaderEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<ReaderEvent> = _events.asSharedFlow()

    /** Export / SAF share flows (see [ReaderExportCoordinator]). */
    private val exporter = ReaderExportCoordinator(
        scope = viewModelScope,
        dispatchers = dispatchers,
        gateway = exportGateway,
        state = uiState,
        update = { transform -> _uiState.update(transform) },
        emitEvent = { event -> _events.tryEmit(event) },
        notice = ::emitSnackbar,
        mediaId = mediaId,
        supportsOriginalImages = supportsOriginalImages,
        pageLoader = pageLoader,
        offlineOnly = offlineOnly,
    )

    private val autoTrim = ReaderAutoTrim(uiState) { transform -> _uiState.update(transform) }

    /** Primary page buffer (see [ReaderPageBufferController]). */
    private val pageBuffer = ReaderPageBufferController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        pageLoader = pageLoader,
        state = uiState,
        update = { transform -> _uiState.update(transform) },
        offlineOnly = offlineOnly,
        sharedRatios = { sharedAspectRatios },
        autoTrim = autoTrim,
        onRatiosUpdated = ::maybeEvaluateAutoWebtoon,
    )

    /** Slider-drag preview capsule (see [ReaderScrubPreviewController]). */
    private val scrubPreview = ReaderScrubPreviewController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        pageLoader = pageLoader,
        supportsOriginalImages = supportsOriginalImages,
        state = { _uiState.value },
    )

    /** Live scrubber preview for the bottom control bar; `null` while the user is not dragging. */
    internal val scrubPreviewState: StateFlow<ReaderScrubPreview?> = scrubPreview.preview

    /** Auto-page / slideshow loop (see [ReaderAutoPageLoop]). */
    private val autoPageLoop = ReaderAutoPageLoop(
        scope = viewModelScope,
        dispatchers = dispatchers,
        state = uiState,
        update = { transform -> _uiState.update(transform) },
        random = random,
        isUserInteracting = { isUserZoomedOrDragging || isScrubbing },
        jumpToPage = { page -> jumpToPage(page) },
        jumpToChapterPage = { chapterId, page -> jumpToPage(page = page, chapterId = chapterId) },
        jumpToLogicalPage = { page, half -> jumpToLogicalPage(page = page, half = half) },
        preloadNextChapter = { preloadNextSerialChapterIfNeeded() },
        requestNextChapterAtBoundary = ::requestNextChapterAtBoundary,
        notice = ::emitSnackbar,
    )

    /** Appended serial-chapter buffers for the continuous STRIP stream. */
    private val appendedChapters = ReaderAppendedChapterCache(
        scope = viewModelScope,
        dispatchers = dispatchers,
        pageLoader = pageLoader,
        uiState = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
        memoryBudgetBytes = { pageBuffer.budgetBytes },
        maxConcurrency = { pageBuffer.concurrency },
        prefetchAhead = { pageBuffer.prefetchAhead },
        autoTrim = autoTrim,
    )

    private val preferenceController = ReaderPreferenceController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        repository = preferencesRepository,
        siteId = siteId,
        mediaId = mediaId,
        isInvalidSiteId = isInvalidSiteId,
        supportsOriginalImages = supportsOriginalImages,
        state = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
        pageBuffer = pageBuffer,
        appendedChapters = appendedChapters,
        resolveConcurrency = resolveConcurrency,
        emitEvent = { _events.tryEmit(it) },
        notice = ::emitSnackbar,
        recommendedOffscreenBudgetBytes = recommendedOffscreenBudgetBytes,
    )

    private val progressStore = ReaderProgressStore(
        siteId = siteId,
        mediaId = mediaId,
        routeUrl = url,
        isInvalidSiteId = isInvalidSiteId,
        historyRepository = historyRepository,
        subscriptionRepository = subscriptionRepository,
        dispatchers = dispatchers,
        viewModelScope = viewModelScope,
        persistenceScope = persistenceScope,
        clock = clock,
        state = { _uiState.value },
        persistedIncognito = preferenceController::persistedIncognito,
        seriesFor = ::seriesForProgress,
    )

    /** Serial chapters + continuous STRIP viewport (see [ReaderSerialChapterController]). */
    private val chapterController = ReaderSerialChapterController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        route = route,
        siteId = siteId,
        mediaId = mediaId,
        offlineOnly = offlineOnly,
        isInvalidSiteId = isInvalidSiteId,
        uiState = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
        serialChapterLoader = serialChapterLoader,
        pageLoader = pageLoader,
        appendedChapters = appendedChapters,
        progressStore = progressStore,
        handoff = handoff,
        supportsOriginalImages = { supportsOriginalImages },
        onVisiblePagesChanged = ::onVisiblePagesChanged,
        retryPage = ::retryPage,
        dismissSheet = ::dismissSheet,
        emitEvent = { event -> _events.emit(event) },
        tryEmitEvent = { event -> _events.tryEmit(event) },
        notice = ::emitSnackbar,
    )

    private val galleryLoader = ReaderGalleryLoader(
        scope = viewModelScope,
        dispatchers = dispatchers,
        route = route,
        plugin = plugin,
        isInvalidSiteId = isInvalidSiteId,
        initialState = uiState.value,
        pageLoader = pageLoader,
        handoff = handoff,
        historyRepository = historyRepository,
        preferences = preferenceController,
        chapters = chapterController,
        progressStore = progressStore,
        pageBuffer = pageBuffer,
        sharedAspectRatios = sharedAspectRatios,
        update = { transform -> _uiState.update(transform) },
        emitEvent = { _events.emit(it) },
        onRatiosSeeded = ::maybeEvaluateAutoWebtoon,
    )

    private val bookmarks = ReaderBookmarkController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        repository = bookmarkRepository,
        siteId = siteId,
        mediaId = mediaId,
        isInvalidSiteId = isInvalidSiteId,
        uiState = uiState,
        update = { transform -> _uiState.update(transform) },
        clock = clock,
        notice = ::emitSnackbar,
    )

    private val queue = ReaderQueueController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        siteId = siteId,
        mediaId = mediaId,
        queueToken = route.queueToken,
        shelfRepository = shelfRepository,
        playbackQueueStore = playbackQueueStore,
        state = uiState,
        update = { transform -> _uiState.update(transform) },
        flushProgress = progressStore::flush,
        emitEvent = { _events.tryEmit(it) },
    )

    private var isUserZoomedOrDragging = false
    private var isScrubbing = false
    private var autoWebtoonEvaluated = false
    private val onlineThumbnailSemaphore = Semaphore(2)

    init {
        preferenceController.observe()
        autoTrim.observe(viewModelScope)
        bookmarks.observe()
        queue.observe()
        loadGallery()
    }

    private fun maybeEvaluateAutoWebtoon() {
        if (autoWebtoonEvaluated) return
        val state = _uiState.value
        if (!state.preferences.autoWebtoonDetect ||
            state.isPerBookOverride ||
            state.preferences.mode == ReaderMode.STRIP ||
            state.pageNumbers.isEmpty()
        ) {
            return
        }
        val sampleCount = minOf(AutoWebtoonDetector.DEFAULT_SAMPLE_PAGE_COUNT, state.pageNumbers.size)
        val firstPages = state.pageNumbers.take(sampleCount)
        val sampleRatios = LinkedHashMap<Int, Float>(sampleCount)
        for (page in firstPages) {
            val ratio = state.pageAspectRatios[page] ?: sharedAspectRatios[page]
            if (ratio != null && ratio.isFinite() && ratio > 0f) {
                sampleRatios[page] = ratio
            }
        }
        if (sampleRatios.size < sampleCount) return
        autoWebtoonEvaluated = true
        if (AutoWebtoonDetector.isWebtoonFromWidthToHeightRatios(sampleRatios, samplePageCount = sampleCount)) {
            preferenceController.applyAutoWebtoonSwitch(fromMode = state.preferences.mode)
        }
    }

    private fun seriesForProgress(detail: GalleryDetail): RavenRoute.ReaderParent? =
        chapterController.seriesFor(detail)

    fun loadGallery(forceRefresh: Boolean = false) {
        scrubPreview.cancel()
        isScrubbing = false
        autoWebtoonEvaluated = false
        val state = _uiState.value
        val spreadAnchor = state.currentPage.takeIf {
            forceRefresh && state.preferences.mode == ReaderMode.SPREAD && state.pageNumbers.isNotEmpty()
        }
        galleryLoader.load(forceRefresh, spreadAnchor)
    }

    fun onStripViewportProgress(
        anchorChapterId: String,
        anchorPage: Int,
        visiblePagesByChapter: Map<String, Set<Int>>,
        scrollOffsetPx: Int,
        remainingItemsToBottom: Int,
    ) = chapterController.onStripViewportProgress(
        anchorChapterId = anchorChapterId,
        anchorPage = anchorPage,
        visiblePagesByChapter = visiblePagesByChapter,
        scrollOffsetPx = scrollOffsetPx,
        remainingItemsToBottom = remainingItemsToBottom,
    )

    fun retryAppendedChapterPage(chapterMediaId: String, pageNumber: Int) =
        chapterController.retryAppendedChapterPage(chapterMediaId, pageNumber)

    fun completeReaderTutorial() = preferenceController.completeReaderTutorial()

    fun skipAllTutorials() = preferenceController.skipAllTutorials()

    private fun requestNextChapterAtBoundary(): Boolean = chapterController.requestNextChapterAtBoundary()

    fun openPreviousChapter() = chapterController.openPreviousChapter()

    fun openNextChapter() = chapterController.openNextChapter()

    fun openChapter(chapter: MediaItem) = chapterController.openChapter(chapter)

    /** Kept for the reader UI retry affordance. */
    fun preloadNextSerialChapterIfNeeded(forceRetry: Boolean = false) =
        chapterController.preloadNextSerialChapterIfNeeded(forceRetry)

    internal fun warmNextChapter(forceRetry: Boolean = false) = chapterController.warmNextChapter(forceRetry)

    internal fun onStripChapterPullReleased() = chapterController.onStripChapterPullReleased()

    fun refreshChapters() = chapterController.refreshChapters()

    fun onChapterNavigationFailed() = chapterController.onChapterNavigationFailed()

    fun onScreenStarted() = chapterController.onScreenStarted()

    // ---- Viewport, Page & Buffer Updates ----

    fun onViewportOrientationChanged(isLandscape: Boolean) {
        if (_uiState.value.isLandscapeViewport == isLandscape) return
        _uiState.update { it.copy(isLandscapeViewport = isLandscape) }
        val state = _uiState.value
        if (state.pageNumbers.isNotEmpty()) {
            pageBuffer.current()?.updateWindow(
                page = state.currentPage,
                visible = state.currentSheetPages.toSet(),
            )
        }
    }

    fun onVisiblePagesChanged(
        anchorPage: Int,
        visiblePages: Set<Int> = setOf(anchorPage),
        scrollOffsetPx: Int = 0,
    ) {
        val state = _uiState.value
        if (state.pageNumbers.isEmpty()) return
        val safeAnchor = nearestPageIn(state.pageNumbers, anchorPage)
        val safeVisible = visiblePages.filter { it in state.pageNumbers }.toSet().ifEmpty { setOf(safeAnchor) }
        val safeOffset = scrollOffsetPx.coerceAtLeast(0)

        val pageChanged = safeAnchor != state.currentPage
        val offsetChanged = state.preferences.mode == ReaderMode.STRIP && safeOffset != state.stripScrollOffsetPx

        if (pageChanged || offsetChanged) {
            _uiState.update {
                it.copy(
                    currentPage = safeAnchor,
                    stripScrollOffsetPx = if (it.preferences.mode == ReaderMode.STRIP) safeOffset else it.stripScrollOffsetPx,
                )
            }
            progressStore.schedule(page = safeAnchor, scrollOffsetPx = safeOffset)
            queue.onPageChanged(safeAnchor)
        }
        pageBuffer.current()?.updateWindow(page = safeAnchor, visible = safeVisible)
    }

    internal fun onLogicalPageChanged(page: Int, half: WidePageHalf) {
        if (_uiState.value.currentWidePageHalf != half) {
            _uiState.update { it.copy(currentWidePageHalf = half) }
        }
        onVisiblePagesChanged(anchorPage = page, visiblePages = setOf(page))
    }

    internal fun jumpToLogicalPage(page: Int, half: WidePageHalf) {
        val state = _uiState.value
        if (state.pageNumbers.isEmpty()) return
        progressStore.clearPending()
        val target = nearestPageIn(state.pageNumbers, page)
        _uiState.update {
            it.copy(
                currentPage = target,
                currentWidePageHalf = half,
            )
        }
        val visible = _uiState.value.currentSheetPages.toSet()
        pageBuffer.current()?.updateWindow(page = target, visible = visible)
        _events.tryEmit(
            ReaderEvent.ScrollToPage(
                page = target,
                scrollOffsetPx = 0,
                chapterId = mediaId,
                wideHalf = half,
            ),
        )
        progressStore.schedule(page = target, scrollOffsetPx = 0)
        queue.onPageChanged(target)
    }

    fun consumePendingStripRestoreOffset() {
        if (_uiState.value.pendingStripRestoreOffsetPx != null) {
            _uiState.update { it.copy(pendingStripRestoreOffsetPx = null) }
        }
    }

    fun jumpToPage(
        page: Int,
        scrollOffsetPx: Int = 0,
        closeOverlays: Boolean = false,
        chapterId: String = mediaId,
    ) {
        val state = _uiState.value
        val safeOffset = scrollOffsetPx.coerceAtLeast(0)
        if (chapterId != mediaId) {
            chapterController.jumpToAppendedChapter(chapterId, page, scrollOffsetPx, closeOverlays)
            return
        }

        if (state.pageNumbers.isEmpty()) return
        progressStore.clearPending()
        val target = nearestPageIn(state.pageNumbers, page)

        _uiState.update {
            it.copy(
                currentPage = target,
                currentWidePageHalf = WidePageHalf.FULL,
                stripScrollOffsetPx = if (it.preferences.mode == ReaderMode.STRIP) safeOffset else it.stripScrollOffsetPx,
                pendingStripRestoreOffsetPx = if (it.preferences.mode == ReaderMode.STRIP && safeOffset > 0) safeOffset else null,
                activeSheet = if (closeOverlays) ReaderSheet.NONE else it.activeSheet,
                activeQuickPanel = if (closeOverlays) ReaderQuickPanel.NONE else it.activeQuickPanel,
            )
        }
        val visible = _uiState.value.currentSheetPages.toSet()
        pageBuffer.current()?.updateWindow(page = target, visible = visible)
        _events.tryEmit(ReaderEvent.ScrollToPage(page = target, scrollOffsetPx = safeOffset, chapterId = mediaId))
        progressStore.schedule(page = target, scrollOffsetPx = safeOffset)
        queue.onPageChanged(target)
    }

    fun retryPage(pageNumber: Int) {
        pageBuffer.current()?.retry(pageNumber)
    }

    fun onInteractionStateChanged(isZoomedOrDragging: Boolean) {
        isUserZoomedOrDragging = isZoomedOrDragging
    }

    /** Requests a thumbnail preview for [pageNumber] while the scrubber is being dragged. */
    internal fun previewScrubPage(pageNumber: Int) {
        isScrubbing = true
        scrubPreview.previewPage(pageNumber)
    }

    /** Clears the scrubber preview capsule after the drag commits or is cancelled. */
    internal fun endScrubPreview() {
        isScrubbing = false
        scrubPreview.end()
    }

    // ---- Chrome, Panels & Sheets ----

    fun toggleChrome() {
        _uiState.update { state ->
            val nextVisible = !state.chromeVisible
            state.copy(
                chromeVisible = nextVisible,
                activeQuickPanel = if (!nextVisible) ReaderQuickPanel.NONE else state.activeQuickPanel,
            )
        }
    }

    fun setChromeVisible(visible: Boolean) {
        _uiState.update { state ->
            state.copy(
                chromeVisible = visible,
                activeQuickPanel = if (!visible) ReaderQuickPanel.NONE else state.activeQuickPanel,
            )
        }
    }

    fun setShowStatusBar(show: Boolean) = preferenceController.setShowStatusBar(show)

    fun setTapZonesEnabled(enabled: Boolean) = preferenceController.setTapZonesEnabled(enabled)

    fun setAutoSplitWidePages(enabled: Boolean) = preferenceController.setAutoSplitWidePages(enabled)

    fun openSheet(sheet: ReaderSheet) {
        _uiState.update {
            it.copy(
                activeSheet = sheet,
                activeQuickPanel = ReaderQuickPanel.NONE,
            )
        }
    }

    fun dismissSheet() {
        _uiState.update { it.copy(activeSheet = ReaderSheet.NONE) }
    }

    fun toggleQuickPanel(panel: ReaderQuickPanel) {
        _uiState.update { state ->
            val next = if (state.activeQuickPanel == panel) ReaderQuickPanel.NONE else panel
            state.copy(
                chromeVisible = true,
                activeQuickPanel = next,
                activeSheet = ReaderSheet.NONE,
            )
        }
    }

    fun onStripEndReached() {
        val state = _uiState.value
        val atFinalSerialEnd = !state.isSerialComic ||
            (state.hasReachedFinalSerialChapter && state.nextStripChapter == null && !state.isAppendingNextChapter)
        if (state.smoothStripScroll && atFinalSerialEnd) {
            setSmoothStripScroll(false)
            if (state.isSerialComic && state.hasReachedFinalSerialChapter) {
                emitSnackbar("已滚动至最新一话")
            }
        }
        if (state.isSerialComic && state.preferences.mode == ReaderMode.STRIP) {
            if (!atFinalSerialEnd) {
                if (state.smoothStripScroll && state.appendNextChapterError != null && !state.isAppendingNextChapter) {
                    setSmoothStripScroll(false)
                    emitSnackbar("下一话加载失败，连续滚动已暂停")
                    return
                }
                preloadNextSerialChapterIfNeeded(forceRetry = !state.smoothStripScroll)
                return
            }
        }
        val lastPage = state.pageNumbers.lastOrNull() ?: return
        if (state.activeStripChapterId == null) {
            onVisiblePagesChanged(
                anchorPage = lastPage,
                visiblePages = setOf(lastPage),
                scrollOffsetPx = state.stripScrollOffsetPx,
            )
        }
        if (_uiState.value.queueSession?.hasNext == true) {
            _uiState.update { it.copy(showQueueNextCard = true) }
        } else if (!state.isSerialComic) {
            requestNextChapterAtBoundary()
        }
    }

    fun navigateAdjacentPage(forward: Boolean): Boolean {
        val state = _uiState.value
        if (state.preferences.mode == ReaderMode.STRIP && state.appendedChapters.isNotEmpty()) {
            return stepContinuousStrip(state = state, forward = forward, boundary = false)
        }
        if (state.autoSplitWidePages &&
            (state.preferences.mode == ReaderMode.LTR || state.preferences.mode == ReaderMode.RTL)
        ) {
            val nextLogical = adjacentLogicalPage(
                logicalPages = state.logicalPages,
                currentPage = state.currentPage,
                currentHalf = state.currentWidePageHalf,
                forward = forward,
            )
            if (nextLogical != null) {
                jumpToLogicalPage(nextLogical.pageNumber, nextLogical.half)
                return true
            } else if (forward && state.queueSession?.hasNext == true) {
                _uiState.update { it.copy(showQueueNextCard = true) }
                return true
            } else if (forward && requestNextChapterAtBoundary()) {
                return true
            }
            return false
        }
        val nav = state.spreadNavigator ?: return false
        val target = nav.adjacentPage(currentPage = state.currentPage, forward = forward)
        if (target != null) {
            jumpToPage(target)
            return true
        } else if (forward && state.queueSession?.hasNext == true) {
            _uiState.update { it.copy(showQueueNextCard = true) }
            return true
        } else if (forward && requestNextChapterAtBoundary()) {
            return true
        }
        return false
    }

    // ---- Hardware Volume-Key Paging ----

    /**
     * Handles Android hardware Volume Up/Down key events.
     *
     * - Returns `false` when `volumeKeyPaging` is disabled so Android handles media volume normally.
     * - Supports normal (`down -> next, up -> prev`) and reversed (`up -> next, down -> prev`) direction.
     * - Supports long-press jump straight to first / last page via [ReaderSpreadLayout.boundaryPage].
     * - Respects appended STRIP chapters and `autoSplitWidePages` virtual halves so paging never
     *   jumps back to chapter 1 or skips half of a wide spread.
     */
    fun handleVolumeKey(up: Boolean, isLongPress: Boolean): Boolean {
        val state = _uiState.value
        if (!state.preferences.volumeKeyPaging || state.pageNumbers.isEmpty()) {
            return false
        }
        val forward = if (state.preferences.reverseVolumeKeys) up else !up
        if (state.preferences.mode == ReaderMode.STRIP && state.appendedChapters.isNotEmpty()) {
            stepContinuousStrip(state = state, forward = forward, boundary = isLongPress)
            return true
        }
        if (state.autoSplitWidePages &&
            (state.preferences.mode == ReaderMode.LTR || state.preferences.mode == ReaderMode.RTL)
        ) {
            val logical = state.logicalPages
            val target = if (isLongPress) {
                if (forward) logical.lastOrNull() else logical.firstOrNull()
            } else {
                adjacentLogicalPage(logical, state.currentPage, state.currentWidePageHalf, forward)
            }
            if (target != null) {
                jumpToLogicalPage(target.pageNumber, target.half)
            } else if (forward && state.queueSession?.hasNext == true) {
                _uiState.update { it.copy(showQueueNextCard = true) }
            } else if (forward) {
                requestNextChapterAtBoundary()
            }
            return true
        }
        val nav = state.spreadNavigator ?: return false
        val target = if (isLongPress) {
            nav.boundaryPage(forward = forward)
        } else {
            nav.adjacentPage(currentPage = state.currentPage, forward = forward)
        }
        if (target != null) {
            jumpToPage(target)
        } else if (forward && state.queueSession?.hasNext == true) {
            _uiState.update { it.copy(showQueueNextCard = true) }
        } else if (forward) {
            requestNextChapterAtBoundary()
        }
        return true
    }

    private fun stepContinuousStrip(
        state: ReaderUiState,
        forward: Boolean,
        boundary: Boolean,
    ): Boolean {
        val ordered = buildList {
            add(state.mediaId to state.pageNumbers)
            state.appendedChapters.forEach { add(it.mediaId to it.pageNumbers) }
        }
        val activeId = state.displayMediaId
        val activeIdx = ordered.indexOfFirst { it.first == activeId }.takeIf { it >= 0 } ?: 0
        val (chapId, chapPages) = ordered[activeIdx]
        if (chapPages.isEmpty()) return false
        if (boundary) {
            val target = if (forward) chapPages.last() else chapPages.first()
            jumpToPage(page = target, chapterId = chapId)
            return true
        }
        val curPage = state.displayCurrentPage
        val curPageIdx = chapPages.indexOf(curPage).takeIf { it >= 0 }
            ?: chapPages.indexOf(nearestPageIn(chapPages, curPage)).coerceAtLeast(0)
        val nextIdx = curPageIdx + if (forward) 1 else -1
        if (nextIdx in chapPages.indices) {
            jumpToPage(page = chapPages[nextIdx], chapterId = chapId)
            return true
        }
        val neighborChapIdx = activeIdx + if (forward) 1 else -1
        val neighbor = ordered.getOrNull(neighborChapIdx)
        if (neighbor != null && neighbor.second.isNotEmpty()) {
            val targetPage = if (forward) neighbor.second.first() else neighbor.second.last()
            jumpToPage(page = targetPage, chapterId = neighbor.first)
            return true
        }
        if (forward && state.queueSession?.hasNext == true) {
            _uiState.update { it.copy(showQueueNextCard = true) }
            return true
        }
        if (forward && requestNextChapterAtBoundary()) {
            return true
        }
        return false
    }

    // ---- Reader Preferences (Per-Book Override vs Site Default) ----

    fun setPerBookOverride(enabled: Boolean) = preferenceController.setPerBookOverride(enabled)

    fun resetToSiteDefault() = preferenceController.resetToSiteDefault()

    fun setReadingMode(mode: ReaderMode) = preferenceController.setReadingMode(mode)

    fun setReaderFit(fit: ReaderFit) = preferenceController.setReaderFit(fit)

    fun setCropPercent(cropPercent: Int) = preferenceController.setCropPercent(cropPercent)

    fun setColorFilter(filter: ReaderColorFilter) = preferenceController.setColorFilter(filter)

    fun setColorFilterIntensity(percent: Int) = preferenceController.setColorFilterIntensity(percent)

    fun setAutoTrimMargins(enabled: Boolean) = preferenceController.setAutoTrimMargins(enabled)

    fun toggleSpreadPageOffset() {
        preferenceController.updatePreferences {
            val next = if (it.isSpreadShiftedByOne()) 0 else 1
            it.copy(spreadPageOffset = next, spreadPageShift = next)
        }
        refreshSpreadWindow()
    }

    fun toggleSpreadPageShift() = toggleSpreadPageOffset()

    fun setTapZonePreset(preset: TapZonePreset) = preferenceController.setTapZonePreset(preset)

    fun setTapZonesReversed(reversed: Boolean) = preferenceController.setTapZonesReversed(reversed)

    fun setStripPageGapDp(gapDp: Int) = preferenceController.setStripPageGapDp(gapDp)

    fun setSmartEdgeBackground(enabled: Boolean) = preferenceController.setSmartEdgeBackground(enabled)

    fun setAutoWebtoonDetect(enabled: Boolean) = preferenceController.setAutoWebtoonDetect(enabled)

    fun undoAutoWebtoonSwitch() = preferenceController.undoAutoWebtoonSwitch()

    fun dismissAutoWebtoonBanner() = preferenceController.dismissAutoWebtoonBanner()

    fun setMemoryBudgetMb(budgetMb: Int) = preferenceController.setMemoryBudgetMb(budgetMb)

    fun setSpreadSoloWidePages(enabled: Boolean) {
        preferenceController.updatePreferences {
            it.copy(spreadSoloWidePages = enabled)
        }
        refreshSpreadWindow()
    }

    private fun refreshSpreadWindow() {
        val state = _uiState.value
        val visible = state.spreadNavigator?.sheetFor(state.currentPage)?.toSet() ?: setOf(state.currentPage)
        pageBuffer.current()?.updateWindow(page = state.currentPage, visible = visible)
    }

    fun setAutoScrollSpeedDp(speed: Int) = preferenceController.updatePreferences {
        it.copy(autoScrollSpeedDp = speed.coerceIn(STRIP_SCROLL_SPEED_RANGE))
    }

    internal fun onSpreadSheetChanged(sheet: List<Int>) {
        if (sheet.isEmpty()) return
        val current = _uiState.value.currentPage
        onVisiblePagesChanged(if (current in sheet) current else sheet.first(), sheet.toSet())
    }

    fun setCombineCover(combineCover: Boolean) = preferenceController.setCombineCover(combineCover)

    fun setPreferOriginalImages(preferOriginal: Boolean) =
        preferenceController.setPreferOriginalImages(preferOriginal)

    fun setVolumeKeyPaging(enabled: Boolean) = preferenceController.setVolumeKeyPaging(enabled)

    fun setReverseVolumeKeys(reversed: Boolean) = preferenceController.setReverseVolumeKeys(reversed)

    fun setKeepScreenOn(enabled: Boolean) = preferenceController.setKeepScreenOn(enabled)

    /** `-1` = follow system brightness, `0..100` = explicit percent. */
    fun setBrightnessPercent(percent: Int) = preferenceController.setBrightnessPercent(percent)

    fun setStartPosition(position: ReaderStartPosition) = preferenceController.setStartPosition(position)

    // ---- Auto-Page & Slideshow（实现见 ReaderAutoPageLoop）----

    fun setAutoPageInterval(seconds: Int) {
        setSmoothStripScroll(false)
        autoPageLoop.setInterval(seconds)
    }

    fun setSmoothStripScroll(enabled: Boolean) {
        if (enabled && _uiState.value.preferences.mode != ReaderMode.STRIP) return
        if (enabled) autoPageLoop.setInterval(0)
        _uiState.update {
            if (enabled) {
                it.copy(
                    smoothStripScroll = true,
                    chromeVisible = false,
                    activeQuickPanel = ReaderQuickPanel.NONE,
                    activeSheet = ReaderSheet.NONE,
                )
            } else {
                it.copy(smoothStripScroll = false)
            }
        }
    }

    fun setResumeStripScrollAfterTouch(enabled: Boolean) {
        _uiState.update { it.copy(resumeStripScrollAfterTouch = enabled) }
    }

    fun setAutoPagePausedByLifecycle(paused: Boolean) = autoPageLoop.setPausedByLifecycle(paused)

    fun setSlideshowOrder(order: SlideshowOrder) {
        _uiState.update { it.copy(slideshowOrder = order) }
    }

    // ---- Bookmarks & Single-Image Favorites ----

    fun toggleCurrentPageBookmark(note: String = "") = bookmarks.toggleCurrentPageBookmark(note)

    fun deletePageBookmark(bookmarkId: String) = bookmarks.deletePageBookmark(bookmarkId)

    fun toggleCurrentPageImageFavorite() = bookmarks.toggleCurrentPageImageFavorite()

    // ---- Export & Share (GalleryExporter) ----

    fun exportCurrentPage(mode: ExportMode) = exporter.exportCurrentPage(mode)

    fun exportCbz(rawRangeInput: String? = null) = exporter.exportCbz(rawRangeInput)

    fun exportPages(
        pages: List<Int>,
        mode: ExportMode,
        followActiveChapter: Boolean = false,
    ) = exporter.exportPages(pages, mode, followActiveChapter)

    fun prepareShareUris(
        context: Context,
        authority: String,
        prepared: PreparedExport,
    ): List<Uri> = exporter.prepareShareUris(context, authority, prepared)

    fun completeSafExport(
        prepared: PreparedExport,
        targetUri: Uri?,
        isTree: Boolean,
        contentResolver: ContentResolver,
    ) = exporter.completeSafExport(prepared, targetUri, isTree, contentResolver)

    suspend fun loadThumbnailBitmap(pageNumber: Int, targetSizePx: Int = 360): Bitmap? {
        val state = _uiState.value
        val detail = state.detail ?: return null
        val ctx = resolveActivePageContext(state, detail, mediaId)
        val loaderCall: suspend () -> Bitmap? = {
            pageLoader.loadThumbnailBitmap(
                detail = ctx.detail,
                pageIndex = pageNumber,
                targetSizePx = targetSizePx,
                preferOriginal = false,
                offlineOnly = offlineOnly,
                sourceRoot = ctx.sourceRoot,
            )
        }
        return try {
            if (offlineOnly || siteId.isLocal) {
                loaderCall()
            } else {
                onlineThumbnailSemaphore.withPermit { loaderCall() }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    // ---- Sequential Queue Advancement ----

    fun dismissQueueNextCard() = queue.dismissQueueNextCard()

    fun endQueueSession() = queue.endQueueSession()

    fun advanceQueue(): Boolean = queue.advanceQueue()

    fun rollbackQueueAdvance(previous: PlaybackQueueSession, replacement: PlaybackQueueSession) =
        queue.rollbackQueueAdvance(previous, replacement)

    // ---- 进度持久化（750ms 防抖 + 立即冲刷；实现见 ReaderProgressStore）----

    /** Cancels any pending debounce timer and flushes the latest reading progress immediately. */
    fun flushProgress() = progressStore.flush()

    /** Suspend helper for immediate deterministic flushing (e.g., tests or pre-navigation). */
    suspend fun flushProgressNow() = progressStore.flushNow()


    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun emitSnackbar(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    override fun onCleared() {
        autoPageLoop.cancel()
        chapterController.cancel()
        exporter.cancel()
        progressStore.cancel()
        scrubPreview.cancel()
        pageBuffer.close()
        flushProgress()
        appendedChapters.closeAll()
        super.onCleared()
    }

    companion object {
        const val PROGRESS_SAVE_DEBOUNCE_MS: Long = 750L
        val ALLOWED_AUTO_PAGE_INTERVALS: List<Int> = listOf(0, 3, 5, 10, 20, 30)
    }
}
