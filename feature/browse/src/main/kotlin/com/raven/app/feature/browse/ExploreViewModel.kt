package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.datastore.DiscoveryInterest
import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.displayLabel
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reactive UI state for [ExploreScreen]. */
data class ExploreUiState(
    val activeSite: SiteDescriptor? = null,
    val allSites: List<SiteDescriptor> = emptyList(),
    val pinnedSiteIds: List<SiteId> = emptyList(),
    val dynamicSiteSorting: Boolean = true,
    val siteOpenCounts: Map<SiteId, Int> = emptyMap(),
    val startupDefaultSiteId: SiteId? = null,
    val filter: ExploreFilterState = ExploreFilterState(),
    val requestedSectionSpec: SiteSectionSpec? = null,
    val availableSections: List<SiteSectionSpec> = emptyList(),
    val channelAccess: ChannelAccess = ChannelAccess(),
    val availableSorts: List<FeedSort> = listOf(FeedSort.NEWEST),
    val supportedFilters: Set<AdvancedFilterField> = emptySet(),
    val directorySections: List<SiteSectionSpec> = emptyList(),
    val mediaKinds: List<MediaKind> = emptyList(),
    internal val browsableKinds: Map<SiteId, Set<MediaKind>> = emptyMap(),
    val canBrowseFeed: Boolean = false,
    val isBrowsing: Boolean = false,
    val interests: ExploreInterestState = ExploreInterestState(),
    val supportsLanguageFilter: Boolean = false,
    val supportsAdvancedFilters: Boolean = false,
    val effectiveMediaKind: MediaKind = MediaKind.VIDEO,
    val items: List<MediaItem> = emptyList(),
    val watchProgressMap: Map<String, Float> = emptyMap(),
    val readingProgressMap: Map<String, Float> = emptyMap(),
    val watchLaterKeys: Set<String> = emptySet(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
    val connectionIssue: Boolean = false,
    val paginationErrorMessage: String? = null,
    val hasMore: Boolean = false,
    val currentPage: Int = 1,
    val pageTitle: String? = null,
    val privateFeedEpoch: Long? = null,
    val accountFilterEpoch: Long? = null,
    val watchLaterFeed: AccountWatchLaterFeed? = null,
    val filteredOutCount: Int = 0,
) {
    val selectedSectionSpec: SiteSectionSpec?
        get() = availableSections.firstOrNull { it.id == filter.section }
            ?: availableSections.firstOrNull { !filter.category.isNullOrBlank() && it.category == filter.category }

    val hasActiveFilter: Boolean get() = !filter.isEmpty

    val activeFilterSummary: List<String>
        get() = buildList {
            selectedSectionSpec?.let { add(it.channelLabel) }
                ?: filter.category?.takeIf { it.isNotBlank() }?.let { add(it) }
                ?: filter.section?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (filter.sort != FeedSort.DEFAULT) add(filter.sort.displayLabel())
            if (supportsLanguageFilter && filter.language != ComicLanguage.ALL) {
                add(filter.language.displayLabel())
            }
            if (!filter.advancedFilters.isEmpty) add("高级筛选")
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreViewModel(
    siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    historyRepository: HistoryRepository,
    shelfRepository: ShelfRepository,
    private val dispatchers: AppDispatchers,
    dependencies: ExploreViewModelDependencies = ExploreViewModelDependencies(),
) : ViewModel() {
    private val tagDictionary = dependencies.tagDictionary
    private val tagDictionaryRepository = dependencies.tagDictionaryRepository
    private val favoriteRepository = dependencies.favoriteRepository
    private val downloadStateRepository = dependencies.downloadStateRepository
    private val downloadEnqueuer = dependencies.downloadEnqueuer
    private val privateLibrary = dependencies.privateLibrary
    private val sessionStore = dependencies.sessionStore
    private val discoveryHome = dependencies.discoveryHome
    private val connectionWarmer = dependencies.connectionWarmer
    private val sites = BrowseSiteSelection(siteRegistry, privateLibrary, preferencesRepository, viewModelScope)
    private val selection = ExploreSiteSelection(sites, siteRegistry, preferencesRepository, viewModelScope)
    private val requests = ExploreFeedRequests()
    private val loader = ExploreFeedLoader(
        viewModelScope, dispatchers, siteRegistry, sites, requests, sessionStore,
    )
    private val filters = ExploreFilterEditor(viewModelScope, preferencesRepository, siteRegistry, requests, sessionStore)
    internal val filterEditGuard = filters::editGuard
    private val interests = ExploreInterests(siteRegistry)
    private val publicVisibility = privateLibrary?.observe(includeUnlocked = false) ?: flowOf<PrivateLibraryVisibility?>(null)
    private val cards = BrowseCardController(
        viewModelScope, dispatchers.io, shelfRepository, favoriteRepository, downloadStateRepository, downloadEnqueuer,
        downloadSiteIds = selection.selection.map { it?.siteId ?: SiteId.GLOBAL }.distinctUntilChanged(),
    )

    val shelfPickerShelves: StateFlow<List<ShelfWithSummary>> get() = cards.shelves.shelves
    val inspectedShelfIds: StateFlow<Set<String>> get() = cards.shelves.inspectedShelfIds
    val favoriteKeys = cards.favoriteKeys
    val downloadStates = cards.downloadStates
    val actionMessage = cards.actionMessage

    private val loadKeyFlow = combine(preferencesRepository.settings, selection.selection, filters.result, sites.visibility) {
            settings, selected, result, policy ->
        val current = selected?.takeIf { policy?.allowsSite(it.siteId) != false }
        val siteId = current?.siteId ?: SiteId.GLOBAL
        val plugin = siteRegistry.get(siteId)
        val private = settings.isDiscoveryPrivate(siteId)
        val opened = result?.takeIf { it.scope == current && it.isPrivate == private }
        val stored = settings.exploreFilterFor(siteId).takeIf { !private && current?.kind == plugin?.descriptor?.primaryKind }
            ?.takeUnless { requests.section(plugin, it)?.accountList != null }
        val filter = requests.normalize(plugin, opened?.filter ?: stored ?: ExploreFilterState(), current?.kind)
        ExploreLoadKey(
            siteId, current?.kind, filter, 0L, opened != null && plugin?.canBrowseDiscoveryFeed(current?.kind) == true,
            requiresAuth = plugin?.authProvider?.requiresAuthGate == true ||
                requests.requestedSection(plugin, filter, current?.kind)?.requiresAuth == true,
            pluginVersion = siteRegistry.version(siteId),
            accountEpoch = opened?.accountEpoch,
            isPrivate = private,
        )
    }.distinctUntilChanged().flatMapLatest { key ->
        sessionStore.browseEpochFlow(siteRegistry.get(key.siteId)).mapNotNull { browseEpoch ->
            // The editor will replace a stale draft. Never pair its filters with a new session in the meantime.
            if (key.accountEpoch != null && key.accountEpoch != (sessionStore?.authEpoch(key.siteId) ?: 0L)) null
            else key.copy(authEpoch = browseEpoch)
        }
    }

    // Only the landing page needs the icon state. Loading a list always performs its own gate check.
    internal val channelAccess = loadKeyFlow.mapLatest { key ->
        val plugin = siteRegistry.get(key.siteId)
        if (key.isBrowsing || plugin == null || plugin.descriptor.sections.none { it.accountList != null }) return@mapLatest ChannelAccess()
        val auth = withContext(dispatchers.io) { plugin.authProvider.channelAuthState() }
        ChannelAccess(auth.isAuthenticated && key.authEpoch == sessionStore.browseEpoch(plugin))
    }

    private val feedState = ExploreFeedStateFlow(siteRegistry, sites, requests, tagDictionary, sessionStore)
        .observe(
            preferencesRepository.settings, loadKeyFlow, loader.state, historyRepository, shelfRepository, tagDictionaryRepository,
        ).observeFeedRequests(loadKeyFlow, loader::loadIfNeeded) {
            loader.stop()
            filters.discardAccountInput()
        }

    // A single Explore screen alternates between public and private feeds. Never replay a private result.
    private val feedSharing = SharingStarted { subscribers ->
        combine(subscribers, loader.state) { count, network ->
            when {
                count > 0 -> SharingCommand.START
                network.loadedKey?.requiresAuth == true -> SharingCommand.STOP_AND_RESET_REPLAY_CACHE
                else -> SharingCommand.STOP
            }
        }.distinctUntilChanged().mapLatest { command ->
            if (command == SharingCommand.STOP) delay(5_000L)
            command
        }
    }

    val uiState = combine(
        feedState, preferencesRepository.settings, publicVisibility,
        preferencesRepository.discovery.preferences, discoveryHome?.candidates ?: flowOf(emptyList()),
    ) { state, settings, visibility, discovery, home ->
        state.copy(interests = interests.state(state, settings, visibility, discovery.interest, home))
    }
        .stateIn(viewModelScope, feedSharing, ExploreUiState())

    fun selectSite(siteId: SiteId) {
        val site = uiState.value.allSites.firstOrNull { it.id == siteId } ?: return
        val kind = selection.kindFor(site, uiState.value.effectiveMediaKind) ?: return
        val warmer = connectionWarmer
        if (warmer != null) {
            viewModelScope.launch(dispatchers.io) {
                if (!preferencesRepository.currentSettings().isIncognitoForSite(siteId)) {
                    warmer.warmSite(siteId, preconnectPrimary = true)
                }
            }
        }
        selectScope(site, kind)
    }

    fun warmCandidateSites(candidates: List<SiteDescriptor>) {
        val warmer = connectionWarmer ?: return
        if (candidates.isEmpty()) return
        val activeId = uiState.value.activeSite?.id
        viewModelScope.launch(dispatchers.io) {
            val settings = preferencesRepository.currentSettings()
            if (settings.incognitoMode) return@launch
            val eligible = candidates.filterNot { settings.isIncognitoForSite(it.id) || it.id in settings.hiddenSiteIds }
            warmer.warmCandidateSites(eligible, activeId)
        }
    }

    fun selectKind(kind: MediaKind) {
        val state = uiState.value
        val site = state.activeSite?.takeIf { kind in state.browsableKinds[it.id].orEmpty() }
            ?: state.allSites.firstOrNull { kind in state.browsableKinds[it.id].orEmpty() } ?: return
        selectScope(site, kind)
    }

    private fun selectScope(site: SiteDescriptor, kind: MediaKind) {
        if (currentScope(site.id) != DiscoveryScope(site.id, kind) || uiState.value.activeSite?.id != site.id) filters.close()
        selection.select(site, kind)
    }

    private fun currentScope(siteId: SiteId? = uiState.value.activeSite?.id): DiscoveryScope? = siteId?.let { id ->
        val state = uiState.value
        val site = state.allSites.firstOrNull { it.id == id } ?: return null
        val preferred = state.effectiveMediaKind.takeIf { state.activeSite?.id == id }
        selection.kindFor(site, preferred)?.let { kind -> DiscoveryScope(id, kind) }
    }

    fun openResults() = filters.open(currentScope())
    fun closeResults() = filters.close()

    fun saveInterest(section: SiteSectionSpec?, tag: TagRef?) {
        val state = uiState.value
        val scope = currentScope()?.copy(kind = state.interestKind) ?: return
        if (!state.interests.canChoose || section?.requiresAuth == true) return
        if (section != null && section !in state.availableSections) return
        if (tag != null && tag !in state.interests.tags) return
        viewModelScope.launch {
            val settings = preferencesRepository.currentSettings()
            val policy = privateLibrary?.current(includeUnlocked = false)
            if (interests.isPublic(scope, settings, policy)) {
                preferencesRepository.discovery.setInterest(DiscoveryInterest(scope, section?.id, tag?.copy(url = "", count = null)))
            }
        }
    }

    fun setInterestEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.discovery.setInterestEnabled(enabled) }
    }

    fun clearInterest() {
        viewModelScope.launch { preferencesRepository.discovery.clearInterest() }
    }

    fun togglePinnedSite(siteId: SiteId) = sites.togglePinnedSite(siteId)
    fun reorderPinnedSites(siteIds: List<SiteId>) = sites.reorderPinnedSites(siteIds)
    fun setDynamicSiteSorting(enabled: Boolean) = sites.setDynamicSiteSorting(enabled)
    fun setStartupDefaultSiteId(siteId: SiteId?) = sites.setStartupDefaultSiteId(siteId)
    fun selectSection(section: SiteSectionSpec?, siteId: SiteId? = uiState.value.activeSite?.id) = filters.selectSection(currentScope(siteId), section)
    fun selectSort(sort: FeedSort, siteId: SiteId? = uiState.value.activeSite?.id) = filters.selectSort(currentScope(siteId), sort)
    fun selectLanguage(language: ComicLanguage, siteId: SiteId? = uiState.value.activeSite?.id) = filters.selectLanguage(currentScope(siteId), language)
    fun applyAdvancedFilters(
        filters: AdvancedSearchFilters,
        language: ComicLanguage = ComicLanguage.ALL,
        siteId: SiteId? = uiState.value.activeSite?.id,
    ) = this.filters.applyAdvancedFilters(currentScope(siteId), filters, language)
    fun resetAdvancedFilters(siteId: SiteId? = uiState.value.activeSite?.id) = filters.resetAdvancedFilters(currentScope(siteId))
    fun setDateRange(publishedFrom: String?, publishedTo: String?, siteId: SiteId? = uiState.value.activeSite?.id) =
        filters.setDateRange(currentScope(siteId), publishedFrom, publishedTo)
    fun clearFilters(siteId: SiteId? = uiState.value.activeSite?.id) = filters.clearFilters(currentScope(siteId))
    fun refresh() = loader.refresh()
    fun loadNextPage() = loader.loadNextPage()

    fun inspectShelfTarget(item: MediaItem?) = cards.shelves.inspectItem(item)
    fun toggleWatchLater(item: MediaItem) = cards.shelves.toggleWatchLater(item)
    fun setShelfMembership(shelfId: String, item: MediaItem, add: Boolean) = cards.shelves.setMembership(shelfId, item, add)
    fun createShelfAndAdd(name: String, item: MediaItem) = cards.shelves.createShelfAndAdd(name, item)
    fun toggleFavorite(item: MediaItem) { cards.media?.toggleFavorite(item) }
    fun downloadMedia(item: MediaItem) { cards.media?.download(item) }
    fun clearActionMessage(id: Long) { cards.media?.clearMessage(id) }

    /** Kept for signature compatibility; Explore does not restore scroll anchors so disk writes are skipped. */
    @Suppress("UNUSED_PARAMETER")
    fun saveBrowsePosition(workId: String, throughPage: Int = uiState.value.currentPage) = Unit
}
