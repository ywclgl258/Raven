package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReadingSessionKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.random.Random

internal class ReaderSessionControllers(
    private val session: ReaderSession,
    private val scope: CoroutineScope,
    route: RavenRoute.Reader,
    pageLoader: ReaderPageLoader,
    serialChapterLoader: SerialChapterLoader,
    private val exportGateway: GalleryExportGateway,
    historyRepository: HistoryRepository,
    bookmarkRepository: BookmarkRepository,
    preferencesRepository: PreferencesRepository,
    shelfRepository: ShelfRepository,
    playbackQueueStore: PlaybackQueueStore,
    private val dispatchers: AppDispatchers,
    private val persistenceScope: CoroutineScope?,
    random: Random,
    clock: () -> Long,
    resolveConcurrency: (Int) -> Int,
    subscriptionRepository: SubscriptionRepository?,
    handoff: ReaderChapterHandoff,
    recommendedOffscreenBudgetBytes: Long,
    downloadGateway: GalleryDownloadGateway?,
    readingSessionRepository: ReadingSessionRepository?,
) {
    val exporter = ReaderExportCoordinator(
        scope = scope, dispatchers = dispatchers, gateway = exportGateway, state = session.uiState,
        update = session::update, emitEvent = session::tryEmitEvent, notice = session::notice,
        mediaId = session.mediaId, supportsOriginalImages = session.supportsOriginalImages,
        pageLoader = pageLoader, offlineOnly = session.offlineOnly,
    )
    private val autoTrim = ReaderAutoTrim(session.uiState, session::update)
    private val pageBuffer = ReaderPageBufferController(
        scope = scope, dispatchers = dispatchers, pageLoader = pageLoader, state = session.uiState,
        update = session::update, offlineOnly = session.offlineOnly, sharedRatios = { session.sharedAspectRatios },
        autoTrim = autoTrim, viewportDecodeBudget = { session.viewportDecodeBudget },
        onRatiosUpdated = ::maybeEvaluateAutoWebtoon,
    )
    private val scrubPreview = ReaderScrubPreviewController(
        scope = scope, dispatchers = dispatchers, pageLoader = pageLoader,
        supportsOriginalImages = session.supportsOriginalImages, state = { session.state },
    )
    val scrubPreviewState = scrubPreview.preview
    private val appendedChapters = ReaderAppendedChapterCache(
        scope = scope, dispatchers = dispatchers, pageLoader = pageLoader,
        uiState = { session.state }, update = session::update, memoryBudgetBytes = { pageBuffer.budgetBytes },
        maxConcurrency = { pageBuffer.concurrency }, prefetchAhead = { pageBuffer.prefetchAhead }, autoTrim = autoTrim,
        viewportDecodeBudget = { session.viewportDecodeBudget },
    )
    val preferences = ReaderPreferenceController(
        scope = scope, dispatchers = dispatchers, repository = preferencesRepository,
        siteId = session.siteId, mediaId = session.mediaId, isInvalidSiteId = session.isInvalidSiteId,
        supportsOriginalImages = session.supportsOriginalImages, state = { session.state }, update = session::update,
        pageBuffer = pageBuffer, appendedChapters = appendedChapters, resolveConcurrency = resolveConcurrency,
        emitEvent = { session.tryEmitEvent(it) }, notice = session::notice,
        recommendedOffscreenBudgetBytes = recommendedOffscreenBudgetBytes,
    )
    val presentation = ReaderPresentation(session, scrubPreview, preferences)
    val progress = ReaderProgressStore(
        siteId = session.siteId, mediaId = session.mediaId, routeUrl = route.url, isInvalidSiteId = session.isInvalidSiteId,
        historyRepository = historyRepository, subscriptionRepository = subscriptionRepository,
        dispatchers = dispatchers, viewModelScope = scope, persistenceScope = persistenceScope, clock = clock,
        state = { session.state }, preferencesRepository = preferencesRepository, seriesFor = ::seriesForProgress,
    )
    private val chapterReadState = ReaderChapterReadState(
        scope = scope, siteId = session.siteId, isInvalidSiteId = session.isInvalidSiteId,
        historyRepository = historyRepository, update = session::update,
    )
    private val chapterDownloads = ReaderChapterDownloads(
        scope = scope, dispatchers = dispatchers, siteId = session.siteId,
        isInvalidSiteId = session.isInvalidSiteId, gateway = downloadGateway, update = session::update,
    )
    val chapters = ReaderSerialChapterController(
        scope = scope, dispatchers = dispatchers, route = route, siteId = session.siteId, mediaId = session.mediaId,
        offlineOnly = session.offlineOnly, isInvalidSiteId = session.isInvalidSiteId,
        uiState = { session.state }, update = session::update, serialChapterLoader = serialChapterLoader,
        pageLoader = pageLoader, appendedChapters = appendedChapters, progressStore = progress, handoff = handoff,
        supportsOriginalImages = { session.supportsOriginalImages },
        onVisiblePagesChanged = ::onVisiblePagesChanged, retryPage = { page -> pageBuffer.current()?.retry(page) },
        dismissSheet = presentation::dismissSheet, emitEvent = session::emitEvent,
        tryEmitEvent = { session.tryEmitEvent(it) }, notice = session::notice,
    )
    private val galleryLoader = ReaderGalleryLoader(
        scope = scope, dispatchers = dispatchers, route = route, plugin = session.plugin,
        isInvalidSiteId = session.isInvalidSiteId, initialState = session.state, pageLoader = pageLoader,
        handoff = handoff, historyRepository = historyRepository, preferences = preferences, chapters = chapters,
        progressStore = progress, pageBuffer = pageBuffer, sharedAspectRatios = session.sharedAspectRatios,
        update = session::update, emitEvent = session::emitEvent, onRatiosSeeded = ::maybeEvaluateAutoWebtoon,
    )
    val bookmarks = ReaderBookmarkController(
        scope = scope, dispatchers = dispatchers, repository = bookmarkRepository,
        siteId = session.siteId, mediaId = session.mediaId, isInvalidSiteId = session.isInvalidSiteId,
        uiState = session.uiState, update = session::update, clock = clock, notice = session::notice,
    )
    val queue = ReaderQueueController(
        scope = scope, dispatchers = dispatchers, siteId = session.siteId, mediaId = session.mediaId,
        queueToken = route.queueToken, shelfRepository = shelfRepository, playbackQueueStore = playbackQueueStore,
        state = session.uiState, update = session::update, flushProgress = progress::flush,
        emitEvent = session::tryEmitEvent, notice = session::notice,
    )
    val sessionRecorder = ReadingSessionRecorder(
        scope = scope, repository = readingSessionRepository, siteId = session.siteId,
        mediaKind = ReadingSessionKind.COMIC, mediaId = { session.state.displayMediaId },
        mediaTitle = { session.state.displayTitle },
        flushIntervalMs = COMIC_SESSION_FLUSH_INTERVAL_MS,
    )
    val viewport = ReaderViewportController(
        session, pageBuffer, progress, queue, chapters, onPageRead = sessionRecorder::onPageRead,
    )
    val navigation = ReaderPageNavigation(session, viewport, chapters)
    val thumbnails = ReaderThumbnails(session, pageLoader)
    private val autoPageLoop = ReaderAutoPageLoop(
        scope = scope, dispatchers = dispatchers, state = session.uiState, update = session::update, random = random,
        isUserInteracting = presentation::isUserInteracting,
        jumpToPage = { page -> viewport.jumpToPage(page) },
        jumpToChapterPage = { chapterId, page -> viewport.jumpToPage(page = page, chapterId = chapterId) },
        jumpToLogicalPage = viewport::jumpToLogicalPage,
        preloadNextChapter = { chapters.preloadNextSerialChapterIfNeeded() },
        requestNextChapterAtBoundary = chapters::requestNextChapterAtBoundary, notice = session::notice,
    )

    fun start() {
        preferences.observe()
        chapterReadState.observe()
        chapterDownloads.observe()
        autoTrim.observe(scope)
        bookmarks.observe()
        queue.observe()
        loadGallery(forceRefresh = false)
    }

    fun loadGallery(forceRefresh: Boolean) {
        presentation.resetForGalleryLoad()
        val state = session.state
        val spreadAnchor = state.currentPage.takeIf {
            forceRefresh && state.preferences.mode == ReaderMode.SPREAD && state.pageNumbers.isNotEmpty()
        }
        galleryLoader.load(forceRefresh, spreadAnchor)
    }

    private fun maybeEvaluateAutoWebtoon() {
        presentation.maybeEvaluateAutoWebtoon()
    }
    private fun seriesForProgress(detail: GalleryDetail): RavenRoute.ReaderParent? = chapters.seriesFor(detail)
    private fun onVisiblePagesChanged(page: Int, visiblePages: Set<Int>, scrollOffsetPx: Int) {
        viewport.onVisiblePagesChanged(page, visiblePages, scrollOffsetPx)
    }

    fun setAutoPageInterval(seconds: Int) {
        setSmoothStripScroll(enabled = false)
        autoPageLoop.setInterval(seconds)
    }

    fun setSmoothStripScroll(enabled: Boolean) {
        if (enabled && session.state.preferences.mode != ReaderMode.STRIP) return
        if (enabled) autoPageLoop.setInterval(0)
        session.update {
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

    fun setAutoPagePausedByLifecycle(paused: Boolean) = autoPageLoop.setPausedByLifecycle(paused)

    fun close() {
        autoPageLoop.cancel()
        sessionRecorder.stop()
        chapters.cancel()
        exporter.cancel()
        val abandoned = session.commands.close().mapNotNull(ReaderEvent::preparedExport)
        val gateway = exportGateway
        if (abandoned.isNotEmpty()) persistenceScope?.launch(dispatchers.io) {
            abandoned.forEach { gateway.discard(it) }
        }
        progress.cancel()
        scrubPreview.cancel()
        pageBuffer.close()
        progress.flush()
        appendedChapters.closeAll()
    }
}
