package com.raven.app.feature.reader

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SERIAL_RESUME_CHAPTER_PICK_NOTICE
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** [GalleryDetailViewModel] 的网关式依赖（页面加载、下载与导出网关）。 */
data class GalleryDetailViewModelDependencies(
    val siteRegistry: SiteRegistry,
    val pageLoader: ReaderPageLoader,
    val localLibraryImporter: LocalLibraryImporter,
    val downloadGateway: GalleryDownloadGateway,
    val exportGateway: GalleryExportGateway,
    val historyRepository: HistoryRepository,
    val favoriteRepository: FavoriteRepository,
    val shelfRepository: ShelfRepository,
    val bookmarkRepository: BookmarkRepository,
    val subscriptionRepository: SubscriptionRepository,
    val preferencesRepository: PreferencesRepository,
    val dispatchers: AppDispatchers,
)

/** [GalleryDetailViewModel] 的可选运行时设置。 */
data class GalleryDetailViewModelOptions(
    val tagDictionary: TagDictionary = TagDictionary.default,
    val clock: () -> Long = System::currentTimeMillis,
    val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    val tagDictionaryRepository: TagDictionaryRepository? = null,
    val likeRepository: LikeRepository? = null,
    val persistenceScope: CoroutineScope? = null,
)

/** [GalleryDetailViewModel] 的仓储式依赖（Koin 装配入口，网关由仓储派生）。 */
data class GalleryDetailRepositoryDependencies(
    val siteRegistry: SiteRegistry,
    val galleryPageRepository: GalleryPageRepository,
    val localLibraryImporter: LocalLibraryImporter,
    val downloadCoordinator: DownloadCoordinator,
    val galleryExporter: GalleryExporter,
    val historyRepository: HistoryRepository,
    val favoriteRepository: FavoriteRepository,
    val shelfRepository: ShelfRepository,
    val bookmarkRepository: BookmarkRepository,
    val subscriptionRepository: SubscriptionRepository,
    val preferencesRepository: PreferencesRepository,
    val dispatchers: AppDispatchers,
)

/** Owns the screen state and export commands for [GalleryDetailScreen]. */
class GalleryDetailViewModel(
    route: RavenRoute.GalleryDetail,
    dependencies: GalleryDetailViewModelDependencies,
    options: GalleryDetailViewModelOptions = GalleryDetailViewModelOptions(),
) : ViewModel() {
    constructor(
        route: RavenRoute.GalleryDetail,
        dependencies: GalleryDetailRepositoryDependencies,
        options: GalleryDetailViewModelOptions = GalleryDetailViewModelOptions(),
    ) : this(
        route = route,
        dependencies = GalleryDetailViewModelDependencies(
            siteRegistry = dependencies.siteRegistry,
            pageLoader = RepositoryReaderPageLoader(dependencies.galleryPageRepository),
            localLibraryImporter = dependencies.localLibraryImporter,
            downloadGateway = CoordinatorGalleryDownloadGateway(dependencies.downloadCoordinator),
            exportGateway = MediaGalleryExportGateway(dependencies.galleryExporter),
            historyRepository = dependencies.historyRepository,
            favoriteRepository = dependencies.favoriteRepository,
            shelfRepository = dependencies.shelfRepository,
            bookmarkRepository = dependencies.bookmarkRepository,
            subscriptionRepository = dependencies.subscriptionRepository,
            preferencesRepository = dependencies.preferencesRepository,
            dispatchers = dependencies.dispatchers,
        ),
        options = options,
    )

    private val siteRegistry = dependencies.siteRegistry
    private val pageLoader = dependencies.pageLoader
    // Cached and local pages also hold their original bytes until thumbnail decoding finishes.
    private val previewPermits = Semaphore(2)
    private val localLibraryImporter = dependencies.localLibraryImporter
    private val downloadGateway = dependencies.downloadGateway
    private val exportGateway = dependencies.exportGateway
    private val historyRepository = dependencies.historyRepository
    private val favoriteRepository = dependencies.favoriteRepository
    private val shelfRepository = dependencies.shelfRepository
    private val bookmarkRepository = dependencies.bookmarkRepository
    private val subscriptionRepository = dependencies.subscriptionRepository
    private val preferencesRepository = dependencies.preferencesRepository
    private val dispatchers = dependencies.dispatchers
    private val tagDictionary = options.tagDictionary
    private val clock = options.clock
    private val mediaTagCacheRepository = options.mediaTagCacheRepository
    private val tagDictionaryRepository = options.tagDictionaryRepository
    private val likeRepository = options.likeRepository
    private val persistenceScope = options.persistenceScope

    private val parsedSiteId = runCatching { SiteId.of(route.siteId) }.getOrNull()
    private val plugin = parsedSiteId?.let(siteRegistry::record)
    internal val work = plugin.readerWork(viewModelScope, route.url, dispatchers, route.offlineOnly)
    private val descriptor = plugin?.descriptor
    private val _uiState = MutableStateFlow(initialGalleryDetailState(route, parsedSiteId, descriptor))
    private val siteId = _uiState.value.siteId
    val uiState: StateFlow<GalleryDetailUiState> = _uiState.asStateFlow()

    internal val commands = ReaderPendingCommands<GalleryDetailEvent.RequestSaveDocument>()
    internal val pendingCommands = commands.state
    internal fun state() = _uiState.value

    internal suspend fun loadPreview(page: Int): android.graphics.Bitmap? {
        val state = state()
        val detail = state.detail ?: return null
        if (page !in 1..maxOf(detail.pageCount, detail.pages.size)) return null
        if (state.offlineOnly && page !in state.downloadedPages) return null
        return previewPermits.withPermit {
            pageLoader.loadThumbnailBitmap(
                detail = detail,
                pageIndex = page,
                targetSizePx = 360,
                preferOriginal = false,
                offlineOnly = state.offlineOnly || state.isLocal,
                sourceRoot = state.sourceRoot,
            )
        }
    }

    internal fun update(transform: (GalleryDetailUiState) -> GalleryDetailUiState) = _uiState.update(transform)
    private fun emitSnackbar(message: String) = update {
        it.copy(
            snackbarMessage = message,
            snackbarEventId = it.snackbarEventId + 1L,
        )
    }

    private val similar = GallerySimilarController(
        preferences = preferencesRepository,
        scope = viewModelScope,
        dispatchers = dispatchers,
        siteId = siteId,
        plugin = { plugin },
        state = ::state,
        update = ::update,
    )
    private val personal = GalleryPersonalStateObserver(
        dependencies = GalleryPersonalStateObserverDependencies(
            scope = viewModelScope,
            dispatchers = dispatchers,
            history = historyRepository,
            bookmarks = bookmarkRepository,
            shelves = shelfRepository,
            downloads = downloadGateway,
            preferences = preferencesRepository,
            likes = likeRepository,
            subscriptions = subscriptionRepository,
            favorites = favoriteRepository,
            mediaTags = mediaTagCacheRepository,
            translations = tagDictionaryRepository,
        ),
        bindings = GalleryPersonalStateObserverBindings(
            state = _uiState,
            tagDictionary = tagDictionary,
            similar = similar,
        ),
    )
    internal val loader = GalleryDetailLoader(
        route = route,
        dependencies = GalleryDetailLoaderDependencies(
            parsedSiteId = parsedSiteId,
            plugin = plugin,
            scope = viewModelScope,
            dispatchers = dispatchers,
            pageLoader = pageLoader,
            localLibraryImporter = localLibraryImporter,
            favorites = favoriteRepository,
            siteRegistry = siteRegistry,
            history = historyRepository,
            subscriptions = subscriptionRepository,
            preferences = preferencesRepository,
            downloads = downloadGateway,
        ),
        bindings = GalleryDetailLoaderBindings(
            similar = similar,
            personal = personal,
            state = _uiState,
            snackbar = ::emitSnackbar,
        ),
    )
    internal val library = GalleryLibraryActions(
        viewModelScope, dispatchers, _uiState, favoriteRepository, shelfRepository, likeRepository,
        bookmarkRepository, preferencesRepository, clock, ::emitSnackbar,
    )
    internal val downloadPlanner = GalleryDownloadPlanner(
        viewModelScope, dispatchers, downloadGateway,
        isLocal = { siteId.isLocal },
        uiState = ::state,
        update = ::update,
        snackbar = ::emitSnackbar,
    )
    internal val tagActions = GalleryTagActionController(
        siteId, viewModelScope, dispatchers, clock, favoriteRepository, subscriptionRepository, tagDictionaryRepository,
        state = ::state,
        update = ::update,
        snackbar = ::emitSnackbar,
        label = ::formatTagLabel,
        translateLabel = ::formatTagLabelInternal,
    )
    internal val exporter = GalleryExportController(
        viewModelScope, dispatchers, siteId, route.mediaId, { descriptor }, preferencesRepository, exportGateway, pageLoader,
        state = ::state,
        update = ::update,
        snackbar = ::emitSnackbar,
        emitEvent = commands::publish,
    )

    init {
        if (parsedSiteId != null) {
            personal.start(seriesFollowSupported = !route.offlineOnly && plugin?.seriesSource != null)
        }
        loadDetail()
    }

    internal fun formatTagLabelInternal(tag: TagRef, translateTags: Boolean): String =
        tagDisplayLabel(tag, translateTags, tagDictionary)

    /** Called by the related shelf. Opening only the cover or reader needs no discovery traffic. */
    suspend fun loadSimilarWorks() {
        val current = state()
        val detail = current.detail ?: return
        if (current.offlineOnly || current.isLocal || siteId.isFrozen || current.isLoading) return
        similar.discover(detail, detail.item.id.ifBlank { current.mediaId })
    }

    override fun onCleared() {
        val abandoned = commands.close().map { it.prepared }
        if (abandoned.isEmpty()) return
        val gateway = exportGateway
        persistenceScope?.launch(dispatchers.io) {
            abandoned.forEach { gateway.discard(it) }
        }
    }
}
