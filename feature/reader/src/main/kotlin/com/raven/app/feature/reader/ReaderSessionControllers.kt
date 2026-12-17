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

/** [ReaderSessionControllers] 的仓储与运行时依赖。 */
internal data class ReaderSessionControllersDependencies(
    val session: ReaderSession,
    val scope: CoroutineScope,
    val route: RavenRoute.Reader,
    val pageLoader: ReaderPageLoader,
    val serialChapterLoader: SerialChapterLoader,
    val exportGateway: GalleryExportGateway,
    val historyRepository: HistoryRepository,
    val bookmarkRepository: BookmarkRepository,
    val preferencesRepository: PreferencesRepository,
    val shelfRepository: ShelfRepository,
    val playbackQueueStore: PlaybackQueueStore,
    val dispatchers: AppDispatchers,
)

/** [ReaderSessionControllers] 的运行时选项与回调绑定。 */
internal data class ReaderSessionControllersBindings(
    val persistenceScope: CoroutineScope?,
    val random: Random,
    val clock: () -> Long,
    val resolveConcurrency: (Int) -> Int,
    val subscriptionRepository: SubscriptionRepository?,
    val handoff: ReaderChapterHandoff,
    val recommendedOffscreenBudgetBytes: Long,
    val downloadGateway: GalleryDownloadGateway?,
    val readingSessionRepository: ReadingSessionRepository?,
)

internal class ReaderSessionControllers(
    dependencies: ReaderSessionControllersDependencies,
    bindings: ReaderSessionControllersBindings,
) {
    private val session = dependencies.session
    private val scope = dependencies.scope
    private val route = dependencies.route
    private val pageLoader = dependencies.pageLoader
    private val serialChapterLoader = dependencies.serialChapterLoader
    private val exportGateway = dependencies.exportGateway
    private val historyRepository = dependencies.historyRepository
    private val bookmarkRepository = dependencies.bookmarkRepository
    private val preferencesRepository = dependencies.preferencesRepository
    private val shelfRepository = dependencies.shelfRepository
    private val playbackQueueStore = dependencies.playbackQueueStore
    private val dispatchers = dependencies.dispatchers

    private val persistenceScope = bindings.persistenceScope
    private val random = bindings.random
    private val clock = bindings.clock
    private val resolveConcurrency = bindings.resolveConcurrency
    private val subscriptionRepository = bindings.subscriptionRepository
    private val handoff = bindings.handoff
    private val recommendedOffscreenBudgetBytes = bindings.recommendedOffscreenBudgetBytes
    private val downloadGateway = bindings.downloadGateway
    private val readingSessionRepository = bindings.readingSessionRepository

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
        appendedBuffer = { appendedChapters.bufferFor(it) },
        callbacks = ReaderPageBufferCallbacks(
            onRatiosUpdated = ::maybeEvaluateAutoWebtoon,
            onAlbumPageReady = { page, offset -> progress.schedule(page, offset) },
            onOriginalFallback = { session.notice("原站未提供原图，已显示标准图") },
        ),
    )
    private val scrubPreview = ReaderScrubPreviewController(
        scope = scope, dispatchers = dispatchers, pageLoader = pageLoader,
        supportsOriginalImages = session.supportsOriginalImages, state = { session.state },
    )
    val scrubPreviewState = scrubPreview.preview
    private val appendedChapters: ReaderAppendedChapterCache = ReaderAppendedChapterCache(
        scope = scope, dispatchers = dispatchers, pageLoader = pageLoader,
        uiState = { session.state }, update = session::update, memoryBudgetBytes = { pageBuffer.budgetBytes },
        maxConcurrency = { pageBuffer.concurrency }, prefetchAhead = { pageBuffer.prefetchAhead }, autoTrim = autoTrim,
        viewportDecodeBudget = { session.viewportDecodeBudget },
    )
    val preferences = ReaderPreferenceController(
        dependencies = ReaderPreferenceControllerDependencies(
            scope = scope, dispatchers = dispatchers, repository = preferencesRepository,
            siteId = session.siteId, mediaId = session.mediaId, isInvalidSiteId = session.isInvalidSiteId,
            supportsOriginalImages = session.supportsOriginalImages,
            recommendedOffscreenBudgetBytes = recommendedOffscreenBudgetBytes,
        ),
        bindings = ReaderPreferenceControllerBindings(
            state = { session.state }, update = session::update,
            pageBuffer = pageBuffer, appendedChapters = appendedChapters, resolveConcurrency = resolveConcurrency,
            emitEvent = { session.tryEmitEvent(it) }, notice = session::notice,
        ),
    )
    val presentation = ReaderPresentation(session, scrubPreview, preferences)
    val progress = ReaderProgressStore(
        dependencies = ReaderProgressStoreDependencies(
            siteId = session.siteId, mediaId = session.mediaId, routeUrl = route.url,
            isInvalidSiteId = session.isInvalidSiteId,
            historyRepository = historyRepository, subscriptionRepository = subscriptionRepository,
            preferencesRepository = preferencesRepository,
            dispatchers = dispatchers, viewModelScope = scope,
        ),
        bindings = ReaderProgressStoreBindings(
            persistenceScope = persistenceScope, clock = clock,
            state = { session.state }, seriesFor = ::seriesForProgress,
        ),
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
        dependencies = ReaderSerialChapterControllerDependencies(
            scope = scope, dispatchers = dispatchers, route = route, siteId = session.siteId,
            mediaId = session.mediaId, offlineOnly = session.offlineOnly, isInvalidSiteId = session.isInvalidSiteId,
            serialChapterLoader = serialChapterLoader, pageLoader = pageLoader,
            appendedChapters = appendedChapters, progressStore = progress,
        ),
        bindings = ReaderSerialChapterControllerBindings(
            uiState = { session.state }, update = session::update, handoff = handoff,
            supportsOriginalImages = { session.supportsOriginalImages },
            onVisiblePagesChanged = ::onVisiblePagesChanged, retryPage = { page -> pageBuffer.current()?.retry(page) },
            dismissSheet = presentation::dismissSheet, emitEvent = session::emitEvent,
            tryEmitEvent = { session.tryEmitEvent(it) }, notice = session::notice,
        ),
    )
    private val galleryLoader = ReaderGalleryLoader(
        dependencies = ReaderGalleryLoaderDependencies(
            scope = scope, dispatchers = dispatchers, route = route, plugin = session.plugin,
            isInvalidSiteId = session.isInvalidSiteId, initialState = session.state, pageLoader = pageLoader,
            handoff = handoff, historyRepository = historyRepository,
        ),
        bindings = ReaderGalleryLoaderBindings(
            preferences = preferences, chapters = chapters, progressStore = progress, pageBuffer = pageBuffer,
            sharedAspectRatios = session.sharedAspectRatios,
            update = session::update, emitEvent = session::emitEvent, onRatiosSeeded = ::maybeEvaluateAutoWebtoon,
        ),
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
