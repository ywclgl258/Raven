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
import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.download.ActiveReaderSessions
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.media.reader.ExportMode
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderColorFilter
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.random.Random

class ReaderViewModel internal constructor(
    route: RavenRoute.Reader,
    siteRegistry: SiteRegistry,
    pageLoader: ReaderPageLoader,
    serialChapterLoader: SerialChapterLoader = SiteRegistrySerialChapterLoader(siteRegistry),
    exportGateway: GalleryExportGateway,
    historyRepository: HistoryRepository,
    bookmarkRepository: BookmarkRepository,
    preferencesRepository: PreferencesRepository,
    shelfRepository: ShelfRepository,
    playbackQueueStore: PlaybackQueueStore,
    dispatchers: AppDispatchers,
    persistenceScope: CoroutineScope? = null,
    random: Random = Random.Default,
    clock: () -> Long = System::currentTimeMillis,
    resolveConcurrency: (Int) -> Int = { requested -> requested.coerceIn(1, ReaderBuffer.MAX_CONCURRENT_LOADS) },
    subscriptionRepository: SubscriptionRepository? = null,
    handoff: ReaderChapterHandoff = ReaderChapterHandoff(),
    recommendedOffscreenBudgetBytes: Long = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES,
    downloadGateway: GalleryDownloadGateway? = null,
    readingSessionRepository: ReadingSessionRepository? = null,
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
        downloadGateway: GalleryDownloadGateway? = null,
        readingSessionRepository: ReadingSessionRepository? = null,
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
        downloadGateway = downloadGateway,
        readingSessionRepository = readingSessionRepository,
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

    private val session = ReaderSession(route, siteRegistry, playbackQueueStore)
    private val controllers = ReaderSessionControllers(
        session, viewModelScope, route, pageLoader, serialChapterLoader, exportGateway, historyRepository,
        bookmarkRepository, preferencesRepository, shelfRepository, playbackQueueStore, dispatchers,
        persistenceScope, random, clock, resolveConcurrency, subscriptionRepository, handoff, recommendedOffscreenBudgetBytes,
        downloadGateway, readingSessionRepository,
    )
    internal val preferences = controllers.preferences
    private val chapters = controllers.chapters
    internal val viewport = controllers.viewport
    private val presentation = controllers.presentation
    private val exporter = controllers.exporter
    private val queue = controllers.queue

    val uiState: StateFlow<ReaderUiState> = session.uiState
    val events: SharedFlow<ReaderEvent> = session.events
    internal val stripScrollRequests = session.stripScrollRequests
    internal val pendingCommands = session.commands.state

    internal suspend fun handleCommand(id: Long, action: suspend (ReaderEvent) -> Unit) = session.commands.handle(id, action)
    internal suspend fun openQueuedItem(event: ReaderEvent.OpenNextQueueItem, open: suspend () -> Boolean) = queue.open(event, open)
    internal val scrubPreviewState: StateFlow<ReaderScrubPreview?> = controllers.scrubPreviewState

    init { controllers.start() }

    internal fun protectOpenDownloads(): () -> Unit = session.protectOpenDownloads(activeReaderSessions)
    fun loadGallery(forceRefresh: Boolean = false) = controllers.loadGallery(forceRefresh)
    internal fun onStripViewportProgress(
        anchorChapterId: String,
        anchorPage: Int,
        visiblePagesByChapter: Map<String, Set<Int>>,
        scrollOffsetPx: Int,
        remainingItemsToBottom: Int,
        request: StripScrollRequest? = stripScrollRequests.value,
    ) {
        if (!session.acceptStripProgress(request)) return
        chapters.onStripViewportProgress(anchorChapterId, anchorPage, visiblePagesByChapter, scrollOffsetPx, remainingItemsToBottom)
    }
    fun retryAppendedChapterPage(chapterMediaId: String, pageNumber: Int) = chapters.retryAppendedChapterPage(chapterMediaId, pageNumber)
    fun openPreviousChapter() = chapters.openPreviousChapter()
    fun openNextChapter() = chapters.openNextChapter()
    fun openChapter(chapter: MediaItem) = chapters.openChapter(chapter)
    fun preloadNextSerialChapterIfNeeded(forceRetry: Boolean = false) = chapters.preloadNextSerialChapterIfNeeded(forceRetry)
    internal fun retryAppendNextChapter() = preloadNextSerialChapterIfNeeded(forceRetry = true)
    internal fun onStripChapterPullReleased() = chapters.onStripChapterPullReleased()
    fun refreshChapters() = chapters.refreshChapters()
    fun onChapterNavigationFailed() = chapters.onChapterNavigationFailed()
    fun onScreenStarted() {
        if (pendingCommands.value.none { it.event is ReaderEvent.OpenChapter }) chapters.onScreenStarted()
    }

    fun onViewportOrientationChanged(isLandscape: Boolean) = viewport.onViewportOrientationChanged(isLandscape)
    fun onViewportSizeChanged(widthPx: Int, heightPx: Int) = viewport.onViewportSizeChanged(widthPx, heightPx)
    fun onVisiblePagesChanged(anchorPage: Int, visiblePages: Set<Int> = setOf(anchorPage), scrollOffsetPx: Int = 0) =
        viewport.onVisiblePagesChanged(anchorPage, visiblePages, scrollOffsetPx)
    internal fun onLogicalPageChanged(page: Int, half: WidePageHalf) = viewport.onLogicalPageChanged(page, half)
    internal fun jumpToLogicalPage(page: Int, half: WidePageHalf) = viewport.jumpToLogicalPage(page, half)
    fun jumpToPage(page: Int, scrollOffsetPx: Int = 0, closeOverlays: Boolean = false, chapterId: String = session.mediaId) =
        viewport.jumpToPage(page, scrollOffsetPx, closeOverlays, chapterId)
    fun retryPage(pageNumber: Int) = viewport.retryPage(pageNumber)
    internal fun onSpreadSheetChanged(sheet: List<Int>) = viewport.onSpreadSheetChanged(sheet)
    fun onStripEndReached() = controllers.navigation.onStripEndReached { setSmoothStripScroll(enabled = false) }
    fun navigateAdjacentPage(forward: Boolean): Boolean = controllers.navigation.navigateAdjacentPage(forward)
    fun handleVolumeKey(up: Boolean, isLongPress: Boolean): Boolean = controllers.navigation.handleVolumeKey(up, isLongPress)

    fun onInteractionStateChanged(isZoomedOrDragging: Boolean) = presentation.onInteractionStateChanged(isZoomedOrDragging)
    internal fun previewScrubPage(pageNumber: Int) = presentation.previewScrubPage(pageNumber)
    internal fun endScrubPreview() = presentation.endScrubPreview()
    fun toggleChrome() = presentation.toggleChrome()
    fun setChromeVisible(visible: Boolean) = presentation.setChromeVisible(visible)
    fun openSheet(sheet: ReaderSheet) = presentation.openSheet(sheet)
    fun dismissSheet() = presentation.dismissSheet()
    fun toggleQuickPanel(panel: ReaderQuickPanel) = presentation.toggleQuickPanel(panel)
    fun clearSnackbar() = session.update { it.copy(snackbarMessage = null) }

    fun completeReaderTutorial() = preferences.completeReaderTutorial()
    fun skipAllTutorials() = preferences.skipAllTutorials()
    fun toggleSpreadPageOffset() {
        preferences.updatePreferences {
            val next = if (it.isSpreadShiftedByOne()) 0 else 1
            it.copy(spreadPageOffset = next, spreadPageShift = next)
        }
        viewport.refreshSpreadWindow()
    }
    fun setSpreadSoloWidePages(enabled: Boolean) {
        preferences.updatePreferences { it.copy(spreadSoloWidePages = enabled) }
        viewport.refreshSpreadWindow()
    }

    fun setAutoPageInterval(seconds: Int) = controllers.setAutoPageInterval(seconds)
    fun setSmoothStripScroll(enabled: Boolean) = controllers.setSmoothStripScroll(enabled)
    fun setResumeStripScrollAfterTouch(enabled: Boolean) = session.update { it.copy(resumeStripScrollAfterTouch = enabled) }
    fun setAutoPagePausedByLifecycle(paused: Boolean) = controllers.setAutoPagePausedByLifecycle(paused)
    fun setSlideshowOrder(order: SlideshowOrder) = session.update { it.copy(slideshowOrder = order) }

    fun toggleCurrentPageBookmark(note: String = "") = controllers.bookmarks.toggleCurrentPageBookmark(note)
    fun deletePageBookmark(bookmarkId: String) = controllers.bookmarks.deletePageBookmark(bookmarkId)
    fun toggleCurrentPageImageFavorite(onChanged: ((Boolean) -> Unit)? = null) =
        controllers.bookmarks.toggleCurrentPageImageFavorite(onChanged)
    fun exportCurrentPage(mode: ExportMode) = exporter.exportCurrentPage(mode)
    fun exportCbz(rawRangeInput: String? = null) = exporter.exportCbz(rawRangeInput)
    fun exportPages(pages: List<Int>, mode: ExportMode, followActiveChapter: Boolean = false) =
        exporter.exportPages(pages, mode, followActiveChapter)
    fun prepareShareUris(context: Context, authority: String, prepared: PreparedExport): List<Uri> =
        exporter.prepareShareUris(context, authority, prepared)
    fun completeSafExport(prepared: PreparedExport, targetUri: Uri?, isTree: Boolean, contentResolver: ContentResolver) =
        exporter.completeSafExport(prepared, targetUri, isTree, contentResolver)
    suspend fun loadThumbnailBitmap(pageNumber: Int, targetSizePx: Int = 360): Bitmap? =
        controllers.thumbnails.loadThumbnailBitmap(pageNumber, targetSizePx)

    fun dismissQueueNextCard() = queue.dismissQueueNextCard()
    fun endQueueSession() = queue.endQueueSession()
    fun advanceQueue(): Boolean = queue.advanceQueue()
    fun flushProgress() = controllers.progress.flush()
    suspend fun flushProgressNow() = controllers.progress.flushNow()

    /** Foreground reading-time tracking; the repository drops incognito sites. */
    fun startReadingSession() = controllers.sessionRecorder.start()
    fun stopReadingSession() = controllers.sessionRecorder.stop()

    override fun onCleared() = controllers.close()

    companion object {
        const val PROGRESS_SAVE_DEBOUNCE_MS: Long = 750L
        val ALLOWED_AUTO_PAGE_INTERVALS: List<Int> = listOf(0, 3, 5, 10, 20, 30)
    }
}
