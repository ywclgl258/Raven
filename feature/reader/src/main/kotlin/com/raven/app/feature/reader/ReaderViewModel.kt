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

/** [ReaderViewModel] 的仓储与运行时依赖。 */
internal data class ReaderViewModelDependencies(
    val siteRegistry: SiteRegistry,
    val pageLoader: ReaderPageLoader,
    val serialChapterLoader: SerialChapterLoader = SiteRegistrySerialChapterLoader(siteRegistry),
    val exportGateway: GalleryExportGateway,
    val historyRepository: HistoryRepository,
    val bookmarkRepository: BookmarkRepository,
    val preferencesRepository: PreferencesRepository,
    val shelfRepository: ShelfRepository,
    val playbackQueueStore: PlaybackQueueStore,
    val dispatchers: AppDispatchers,
)

/** [ReaderViewModel] 的运行时选项与回调绑定。 */
internal data class ReaderViewModelBindings(
    val persistenceScope: CoroutineScope? = null,
    val random: Random = Random.Default,
    val clock: () -> Long = System::currentTimeMillis,
    val resolveConcurrency: (Int) -> Int = { requested -> requested.coerceIn(1, ReaderBuffer.MAX_CONCURRENT_LOADS) },
    val subscriptionRepository: SubscriptionRepository? = null,
    val handoff: ReaderChapterHandoff = ReaderChapterHandoff(),
    val recommendedOffscreenBudgetBytes: Long = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES,
    val downloadGateway: GalleryDownloadGateway? = null,
    val readingSessionRepository: ReadingSessionRepository? = null,
    val activeReaderSessions: ActiveReaderSessions? = null,
)

/** [ReaderViewModel] 的仓储式依赖（Koin 装配入口，网关由仓储派生）。 */
internal data class ReaderRepositoryViewModelDependencies(
    val siteRegistry: SiteRegistry,
    val galleryPageRepository: GalleryPageRepository,
    val galleryExporter: GalleryExporter,
    val historyRepository: HistoryRepository,
    val bookmarkRepository: BookmarkRepository,
    val preferencesRepository: PreferencesRepository,
    val shelfRepository: ShelfRepository,
    val playbackQueueStore: PlaybackQueueStore,
    val dispatchers: AppDispatchers,
)

/** [ReaderViewModel] 仓储式入口的运行时选项与回调绑定。 */
internal data class ReaderRepositoryViewModelBindings(
    val applicationScope: CoroutineScope,
    val subscriptionRepository: SubscriptionRepository,
    val handoff: ReaderChapterHandoff,
    val recommendedOffscreenBudgetBytes: Long = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES,
    val downloadGateway: GalleryDownloadGateway? = null,
    val readingSessionRepository: ReadingSessionRepository? = null,
    val activeReaderSessions: ActiveReaderSessions,
)

class ReaderViewModel internal constructor(
    route: RavenRoute.Reader,
    dependencies: ReaderViewModelDependencies,
    bindings: ReaderViewModelBindings = ReaderViewModelBindings(),
) : ViewModel() {
    internal constructor(
        route: RavenRoute.Reader,
        dependencies: ReaderRepositoryViewModelDependencies,
        bindings: ReaderRepositoryViewModelBindings,
    ) : this(
        route = route,
        dependencies = ReaderViewModelDependencies(
            siteRegistry = dependencies.siteRegistry,
            pageLoader = RepositoryReaderPageLoader(dependencies.galleryPageRepository),
            serialChapterLoader = SiteRegistrySerialChapterLoader(dependencies.siteRegistry),
            exportGateway = MediaGalleryExportGateway(dependencies.galleryExporter),
            historyRepository = dependencies.historyRepository,
            bookmarkRepository = dependencies.bookmarkRepository,
            preferencesRepository = dependencies.preferencesRepository,
            shelfRepository = dependencies.shelfRepository,
            playbackQueueStore = dependencies.playbackQueueStore,
            dispatchers = dependencies.dispatchers,
        ),
        bindings = ReaderViewModelBindings(
            persistenceScope = bindings.applicationScope,
            random = Random.Default,
            clock = System::currentTimeMillis,
            resolveConcurrency = { requested ->
                val targetSiteId = try {
                    SiteId.of(route.siteId)
                } catch (_: Throwable) {
                    SiteId.GLOBAL
                }
                dependencies.galleryPageRepository.recommendedImageConcurrency(targetSiteId, requested)
            },
            subscriptionRepository = bindings.subscriptionRepository,
            handoff = bindings.handoff,
            recommendedOffscreenBudgetBytes = bindings.recommendedOffscreenBudgetBytes,
            downloadGateway = bindings.downloadGateway,
            readingSessionRepository = bindings.readingSessionRepository,
            activeReaderSessions = bindings.activeReaderSessions,
        ),
    )

    internal val session = ReaderSession(route, dependencies.siteRegistry, dependencies.playbackQueueStore)
    internal val work = session.plugin.readerWork(viewModelScope, route.url, dependencies.dispatchers, session.offlineOnly)
    internal val controllers = ReaderSessionControllers(
        dependencies = ReaderSessionControllersDependencies(
            session = session,
            scope = viewModelScope,
            route = route,
            pageLoader = dependencies.pageLoader,
            serialChapterLoader = dependencies.serialChapterLoader,
            exportGateway = dependencies.exportGateway,
            historyRepository = dependencies.historyRepository,
            bookmarkRepository = dependencies.bookmarkRepository,
            preferencesRepository = dependencies.preferencesRepository,
            shelfRepository = dependencies.shelfRepository,
            playbackQueueStore = dependencies.playbackQueueStore,
            dispatchers = dependencies.dispatchers,
        ),
        bindings = ReaderSessionControllersBindings(
            persistenceScope = bindings.persistenceScope,
            random = bindings.random,
            clock = bindings.clock,
            resolveConcurrency = bindings.resolveConcurrency,
            subscriptionRepository = bindings.subscriptionRepository,
            handoff = bindings.handoff,
            recommendedOffscreenBudgetBytes = bindings.recommendedOffscreenBudgetBytes,
            downloadGateway = bindings.downloadGateway,
            readingSessionRepository = bindings.readingSessionRepository,
        ),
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

    internal val activeReaderSessions: ActiveReaderSessions? = bindings.activeReaderSessions

    init { controllers.start() }

    override fun onCleared() = controllers.close()

    companion object {
        const val PROGRESS_SAVE_DEBOUNCE_MS: Long = 750L
        val ALLOWED_AUTO_PAGE_INTERVALS: List<Int> = listOf(0, 3, 5, 10, 20, 30)
    }
}
