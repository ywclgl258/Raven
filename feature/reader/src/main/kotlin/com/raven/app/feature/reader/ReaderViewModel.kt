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
    internal val activeReaderSessions: ActiveReaderSessions? = null,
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

    internal val session = ReaderSession(route, siteRegistry, playbackQueueStore)
    internal val controllers = ReaderSessionControllers(
        session, viewModelScope, route, pageLoader, serialChapterLoader, exportGateway, historyRepository,
        bookmarkRepository, preferencesRepository, shelfRepository, playbackQueueStore, dispatchers,
        persistenceScope, random, clock, resolveConcurrency, subscriptionRepository, handoff, recommendedOffscreenBudgetBytes,
        downloadGateway, readingSessionRepository,
    )
    internal val preferences = controllers.preferences
    internal val chapters = controllers.chapters
    internal val viewport = controllers.viewport
    internal val presentation = controllers.presentation
    internal val exporter = controllers.exporter
    internal val queue = controllers.queue

    val uiState: StateFlow<ReaderUiState> = session.uiState
    val events: SharedFlow<ReaderEvent> = session.events
    internal val stripScrollRequests = session.stripScrollRequests
    internal val pendingCommands = session.commands.state

    internal val scrubPreviewState: StateFlow<ReaderScrubPreview?> = controllers.scrubPreviewState

    init { controllers.start() }

    override fun onCleared() = controllers.close()

    companion object {
        const val PROGRESS_SAVE_DEBOUNCE_MS: Long = 750L
        val ALLOWED_AUTO_PAGE_INTERVALS: List<Int> = listOf(0, 3, 5, 10, 20, 30)
    }
}
