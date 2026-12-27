package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Scoped to one media stream on a Home back stack entry; never serialized into navigation or settings. */
class HomeSearchContext internal constructor(internal val key: HomeFeedKey) {
    internal var query: String = ""
}

/** Reactive state for the cinema and masonry layouts in [HomeScreen]. */
data class HomeUiState(
    val activeSite: SiteDescriptor? = null,
    val mediaKinds: List<MediaKind> = emptyList(),
    val mediaKind: MediaKind? = null,
    val searchKind: MediaKind? = null,
    internal val homeSession: String = "",
    val allSites: List<SiteDescriptor> = emptyList(),
    val pinnedSiteIds: List<SiteId> = emptyList(),
    val dynamicSiteSorting: Boolean = true,
    val siteOpenCounts: Map<SiteId, Int> = emptyMap(),
    val startupDefaultSiteId: SiteId? = null,
    val comicLanguage: ComicLanguage = ComicLanguage.ALL,
    val supportsLanguageFilter: Boolean = false,
    val translateTags: Boolean = true,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
    val paginationErrorMessage: String? = null,
    val heroItems: List<MediaItem> = emptyList(),
    val sections: List<FeedSection> = emptyList(),
    val primaryItems: List<MediaItem> = emptyList(),
    val hasMore: Boolean = false,
    val currentPage: Int = 1,
    val followedUpdates: List<MediaItem> = emptyList(),
    val watchProgressMap: Map<String, Float> = emptyMap(),
    val readingProgressMap: Map<String, Float> = emptyMap(),
    val watchLaterKeys: Set<String> = emptySet(),
    val showSiteSwitchTutorial: Boolean = false,
    val showHomeTutorial: Boolean = false,
    val restoredPosition: BrowsePosition? = null,
    internal val browsePositionLoaded: Boolean = false,
    val fromCache: Boolean = false,
    val accountSections: List<SiteSectionSpec> = emptyList(),
    val accountFolder: SiteSectionSpec? = null,
    val featuredSections: List<SiteSectionSpec> = emptyList(),
    val channelAccess: ChannelAccess = ChannelAccess(),
    val isIncognito: Boolean = false,
    val primaryFeedRequest: FeedRequest? = null,
    internal val connectionIssue: Boolean = false,
) {
    val isVideoHome: Boolean get() = (mediaKind ?: activeSite?.primaryKind) == MediaKind.VIDEO
    val isAudioHome: Boolean get() = (mediaKind ?: activeSite?.primaryKind) == MediaKind.AUDIO
    val isGalleryHome: Boolean get() = (mediaKind ?: activeSite?.primaryKind)?.isGallery == true
    val usesCinemaLayout: Boolean get() = isVideoHome
    val hasAccountShortcuts: Boolean
        get() = accountSections.isNotEmpty() || accountFolder != null ||
            activeSite?.hasCapability(SiteCapability.AUTH) == true || activeSite?.hasCapability(SiteCapability.COOKIE_IMPORT) == true
    val isEmpty: Boolean get() = heroItems.isEmpty() && sections.isEmpty() && primaryItems.isEmpty()
}

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    historyRepository: HistoryRepository,
    favoriteRepository: FavoriteRepository,
    shelfRepository: ShelfRepository,
    browsePositionRepository: BrowsePositionRepository,
    private val dispatchers: AppDispatchers,
    dependencies: HomeViewModelDependencies = HomeViewModelDependencies(),
) : ViewModel() {
    private val tagDictionary = dependencies.tagDictionary
    private val sessionStore = dependencies.sessionStore
    private val privateLibrary = dependencies.privateLibrary
    private val connectionWarmer = dependencies.connectionWarmer
    private val sites = BrowseSiteSelection(siteRegistry, privateLibrary, preferencesRepository, viewModelScope)
    private val loader = HomeFeedLoader(
        viewModelScope, dispatchers, siteRegistry, sites, preferencesRepository, sessionStore,
        dependencies.networkConnected, dependencies.snapshotStore, privateLibrary,
        routeEpoch = dependencies.routeEpoch,
    )
    private val positions = HomeBrowsePosition(viewModelScope, browsePositionRepository)
    private val showSiteSwitchTutorial = MutableStateFlow(false)
    private val cards = BrowseCardController(
        viewModelScope, dispatchers.io, shelfRepository, favoriteRepository,
        dependencies.downloadStateRepository, dependencies.downloadEnqueuer,
        downloadSiteIds = combine(preferencesRepository.settings, sites.visibility) { settings, policy ->
            sites.resolve(settings.activeSiteId, policy)
        }.distinctUntilChanged(),
    )

    val shelfPickerShelves: StateFlow<List<ShelfWithSummary>> get() = cards.shelves.shelves
    val inspectedShelfIds: StateFlow<Set<String>> get() = cards.shelves.inspectedShelfIds
    val favoriteKeys = cards.favoriteKeys
    val downloadStates = cards.downloadStates
    val actionMessage = cards.actionMessage

    private val selectedStream = MutableStateFlow<HomeFeedKey?>(null)
    private val searches = mutableMapOf<MediaKind, HomeSearchContext>()

    /** Only a typed search directly above this Home entry can reuse its in-memory draft. */
    fun homeSearchContext(route: RavenRoute.Search): HomeSearchContext? {
        val key = loader.state.value.loadedKey ?: return null
        val kind = key.kind ?: return null
        val plugin = siteRegistry.get(key.siteId)
        if (key.incognito || route.crossSite || route.savedSearchId != null || route.sourceSiteId != key.siteId.value ||
            route.initialMediaKind != kind.name || kind !in plugin.searchMediaKinds() || sites.resolve(key.siteId) != key.siteId ||
            key.pluginVersion != siteRegistry.version(key.siteId) || key.authEpoch != sessionStore.browseEpoch(plugin)
        ) return null
        return searches.getOrPut(kind) { HomeSearchContext(key) }
    }

    private val siteKeyFlow = combine(preferencesRepository.settings, sites.visibility) { settings, policy ->
        val siteId = sites.resolve(settings.activeSiteId, policy)
        HomeFeedKey(siteId, siteRegistry.homeLanguage(siteId, settings), 0L, siteRegistry.version(siteId), settings.isIncognitoForSite(siteId))
    }.distinctUntilChanged().flatMapLatest { base ->
        val plugin = siteRegistry.get(base.siteId)
        val kinds = plugin.homeKinds()
        combine(sessionStore.browseEpochFlow(plugin), selectedStream) { epoch, selection ->
            val session = base.copy(authEpoch = epoch)
            val kind = selection?.takeIf { it.session == session }?.kind ?: plugin?.descriptor?.primaryKind
            session.copy(kind = kind?.takeIf { it in kinds })
        }
    }.distinctUntilChanged().onEach { key ->
        // Keep watching session boundaries while a child destination owns the screen, never fetch in the background.
        if (loader.invalidateSession(key)) {
            searches.clear()
            selectedStream.value = null
        }
    }.shareIn(viewModelScope, SharingStarted.Lazily, replay = 1)

    val uiState = HomeFeedStateFlow(siteRegistry, sites, tagDictionary, sessionStore, dependencies.subscriptions)
        .observe(
            preferencesRepository.settings, siteKeyFlow, loader.state, showSiteSwitchTutorial, positions.dismissedKeys,
            historyRepository, shelfRepository, browsePositionRepository, dependencies.tagDictionaryRepository,
        ).observeFeedRequests(siteKeyFlow, loader::loadIfNeeded, loader::stop)
        .onEach { state ->
            val publicVisibility = privateLibrary?.snapshot(includeUnlocked = false)
            if (privateLibrary == null || publicVisibility != null) dependencies.discoveryHome?.publish(state, publicVisibility)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L, replayExpirationMillis = 0L), HomeUiState())

    init {
        viewModelScope.launch {
            val settings = preferencesRepository.settings.first()
            if (settings.siteSwitchTutorialSeen) return@launch
            val hasWatchHistory = historyRepository.observeWatchProgress(limit = 1).first().isNotEmpty()
            val hasReadingHistory = historyRepository.observeReadingProgress(limit = 1).first().isNotEmpty()
            val hasFavorites = favoriteRepository.observeAll().first().isNotEmpty()
            if (!hasWatchHistory && !hasReadingHistory && !hasFavorites && preferencesRepository.tutorials.consumeSiteSwitchTutorial()) {
                showSiteSwitchTutorial.value = true
            }
        }
    }

    fun selectSite(siteId: SiteId) {
        if (siteRegistry.get(siteId) == null) return
        showSiteSwitchTutorial.value = false
        viewModelScope.launch {
            launch { preferencesRepository.sites.selectActiveSiteAndRecordOpen(siteId) }
            if (!preferencesRepository.currentSettings().isIncognitoForSite(siteId)) {
                launch(dispatchers.io) { connectionWarmer?.warmSite(siteId, preconnectPrimary = true) }
            }
        }
    }

    fun warmCandidateSites(candidates: List<SiteDescriptor>) {
        val warmer = connectionWarmer ?: return
        if (uiState.value.isIncognito || candidates.isEmpty()) return
        val activeId = uiState.value.activeSite?.id
        viewModelScope.launch(dispatchers.io) {
            val settings = preferencesRepository.currentSettings()
            if (settings.incognitoMode) return@launch
            val eligible = candidates.filterNot { settings.isIncognitoForSite(it.id) || it.id in settings.hiddenSiteIds }
            warmer.warmCandidateSites(eligible, activeId)
        }
    }

    fun selectMediaKind(kind: MediaKind) {
        val key = loader.state.value.loadedKey ?: return
        if (kind in siteRegistry.get(key.siteId).homeKinds()) selectedStream.value = key.copy(kind = kind)
    }

    fun togglePinnedSite(siteId: SiteId) = sites.togglePinnedSite(siteId)
    fun reorderPinnedSites(siteIds: List<SiteId>) = sites.reorderPinnedSites(siteIds)
    fun setDynamicSiteSorting(enabled: Boolean) = sites.setDynamicSiteSorting(enabled)
    fun setStartupDefaultSiteId(siteId: SiteId?) = sites.setStartupDefaultSiteId(siteId)

    fun selectComicLanguage(language: ComicLanguage, siteId: SiteId? = uiState.value.activeSite?.id) {
        val targetSite = siteId ?: return
        viewModelScope.launch { preferencesRepository.sites.setSiteLanguage(targetSite, language) }
    }

    fun refresh() = loader.refresh()
    fun loadNextPage() = loader.loadNextPage()
    fun inspectShelfTarget(item: MediaItem?) = cards.shelves.inspectItem(item)
    fun toggleWatchLater(item: MediaItem) = cards.shelves.toggleWatchLater(item)
    fun setShelfMembership(shelfId: String, item: MediaItem, add: Boolean) = cards.shelves.setMembership(shelfId, item, add)
    fun createShelfAndAdd(name: String, item: MediaItem) = cards.shelves.createShelfAndAdd(name, item)
    fun toggleFavorite(item: MediaItem) { cards.media?.toggleFavorite(item) }
    fun downloadMedia(item: MediaItem) { cards.media?.download(item) }
    fun clearActionMessage(id: Long) { cards.media?.clearMessage(id) }

    fun dismissSiteSwitchTutorial() { showSiteSwitchTutorial.value = false }

    fun completeHomeTutorial() {
        viewModelScope.launch(dispatchers.io) { preferencesRepository.tutorials.markTutorialSeen(FeatureTutorialIds.HOME_BROWSE) }
    }

    fun skipAllTutorials() {
        viewModelScope.launch(dispatchers.io) { preferencesRepository.tutorials.markTutorialsSeen(FeatureTutorialIds.ALL) }
    }

    fun saveBrowsePosition(
        workId: String,
        throughPage: Int = loader.state.value.currentPage,
        shelfId: String = "",
        origin: HomeUiState = uiState.value,
    ) = positions.save(workId, throughPage, shelfId, origin)

    fun dismissRestoredPosition(origin: HomeUiState = uiState.value) = positions.dismiss(origin)

    companion object {
        fun homePositionKey(siteId: SiteId, language: ComicLanguage, alternateKind: MediaKind? = null): String =
            "home:${siteId.value}:${language.name}" + (alternateKind?.let { ":${it.name}" } ?: "")
    }
}
