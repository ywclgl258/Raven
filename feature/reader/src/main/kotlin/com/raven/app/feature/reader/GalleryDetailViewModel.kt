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
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Owns the screen state and export commands for [GalleryDetailScreen]. */
class GalleryDetailViewModel(
    route: RavenRoute.GalleryDetail,
    siteRegistry: SiteRegistry,
    pageLoader: ReaderPageLoader,
    localLibraryImporter: LocalLibraryImporter,
    downloadGateway: GalleryDownloadGateway,
    private val exportGateway: GalleryExportGateway,
    historyRepository: HistoryRepository,
    favoriteRepository: FavoriteRepository,
    shelfRepository: ShelfRepository,
    bookmarkRepository: BookmarkRepository,
    subscriptionRepository: SubscriptionRepository,
    preferencesRepository: PreferencesRepository,
    private val dispatchers: AppDispatchers,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    clock: () -> Long = System::currentTimeMillis,
    mediaTagCacheRepository: MediaTagCacheRepository? = null,
    tagDictionaryRepository: TagDictionaryRepository? = null,
    likeRepository: LikeRepository? = null,
    private val persistenceScope: CoroutineScope? = null,
) : ViewModel() {
    constructor(
        route: RavenRoute.GalleryDetail,
        siteRegistry: SiteRegistry,
        galleryPageRepository: GalleryPageRepository,
        localLibraryImporter: LocalLibraryImporter,
        downloadCoordinator: DownloadCoordinator,
        galleryExporter: GalleryExporter,
        historyRepository: HistoryRepository,
        favoriteRepository: FavoriteRepository,
        shelfRepository: ShelfRepository,
        bookmarkRepository: BookmarkRepository,
        subscriptionRepository: SubscriptionRepository,
        preferencesRepository: PreferencesRepository,
        dispatchers: AppDispatchers,
        tagDictionary: TagDictionary = TagDictionary.default,
        clock: () -> Long = System::currentTimeMillis,
        mediaTagCacheRepository: MediaTagCacheRepository? = null,
        tagDictionaryRepository: TagDictionaryRepository? = null,
        likeRepository: LikeRepository? = null,
        persistenceScope: CoroutineScope? = null,
    ) : this(
        route = route,
        siteRegistry = siteRegistry,
        pageLoader = RepositoryReaderPageLoader(galleryPageRepository),
        localLibraryImporter = localLibraryImporter,
        downloadGateway = CoordinatorGalleryDownloadGateway(downloadCoordinator),
        exportGateway = MediaGalleryExportGateway(galleryExporter),
        historyRepository = historyRepository,
        favoriteRepository = favoriteRepository,
        shelfRepository = shelfRepository,
        bookmarkRepository = bookmarkRepository,
        subscriptionRepository = subscriptionRepository,
        preferencesRepository = preferencesRepository,
        dispatchers = dispatchers,
        tagDictionary = tagDictionary,
        clock = clock,
        mediaTagCacheRepository = mediaTagCacheRepository,
        tagDictionaryRepository = tagDictionaryRepository,
        likeRepository = likeRepository,
        persistenceScope = persistenceScope,
    )

    private val parsedSiteId = runCatching { SiteId.of(route.siteId) }.getOrNull()
    private val plugin = parsedSiteId?.let(siteRegistry::get)
    private val descriptor = plugin?.descriptor
    private val _uiState = MutableStateFlow(initialGalleryDetailState(route, parsedSiteId, descriptor))
    private val siteId = _uiState.value.siteId
    val uiState: StateFlow<GalleryDetailUiState> = _uiState.asStateFlow()

    internal val commands = ReaderPendingCommands<GalleryDetailEvent.RequestSaveDocument>()
    internal val pendingCommands = commands.state
    internal fun state() = _uiState.value
    internal fun update(transform: (GalleryDetailUiState) -> GalleryDetailUiState) = _uiState.update(transform)
    private fun emitSnackbar(message: String) = update { it.copy(snackbarMessage = message) }

    private val similar = GallerySimilarController(
        scope = viewModelScope,
        dispatchers = dispatchers,
        siteId = siteId,
        plugin = { plugin },
        state = ::state,
        update = ::update,
    )
    private val personal = GalleryPersonalStateObserver(
        scope = viewModelScope,
        dispatchers = dispatchers,
        state = _uiState,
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
        tagDictionary = tagDictionary,
        similar = similar,
    )
    internal val loader = GalleryDetailLoader(
        route = route,
        parsedSiteId = parsedSiteId,
        plugin = plugin,
        scope = viewModelScope,
        dispatchers = dispatchers,
        pageLoader = pageLoader,
        localLibraryImporter = localLibraryImporter,
        favorites = favoriteRepository,
        similar = similar,
        personal = personal,
        state = _uiState,
        siteRegistry = siteRegistry,
        history = historyRepository,
        subscriptions = subscriptionRepository,
        preferences = preferencesRepository,
        downloads = downloadGateway,
        snackbar = ::emitSnackbar,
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

    override fun onCleared() {
        val abandoned = commands.close().map { it.prepared }
        if (abandoned.isEmpty()) return
        val gateway = exportGateway
        persistenceScope?.launch(dispatchers.io) {
            abandoned.forEach { gateway.discard(it) }
        }
    }
}
