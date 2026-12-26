package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.observeSavedSearch
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SearchViewModel(
    initialRoute: RavenRoute.Search = RavenRoute.Search(),
    dependencies: SearchViewModelDependencies,
    homeSearch: HomeSearchContext? = null,
) : ViewModel() {
    internal val siteRegistry: SiteRegistry = dependencies.siteRegistry
    internal val preferencesRepository: PreferencesRepository = dependencies.preferencesRepository
    internal val dispatchers: AppDispatchers = dependencies.dispatchers
    internal val privateLibrary: PrivateLibraryAccess? = dependencies.privateLibrary

    internal val browseSites = BrowseSiteSelection(siteRegistry, privateLibrary, preferencesRepository, viewModelScope)
    internal val sites = SearchSites(initialRoute, browseSites, dependencies, viewModelScope)
    internal val session = SearchSession(
        initialRoute, viewModelScope, dispatchers, siteRegistry, preferencesRepository,
        dependencies.searchHistoryRepository, privateLibrary, sites, dependencies.sessionStore,
        dependencies.networkConnected, homeSearch, dependencies.tagDictionary, dependencies.routeEpoch,
    )
    internal val input = SearchInputEditor(session, siteRegistry, preferencesRepository, sites, viewModelScope)
    internal val history = SearchHistoryActions(
        viewModelScope, session, sites, siteRegistry, preferencesRepository,
        dependencies.searchHistoryRepository, dependencies.subscriptionRepository,
    )
    internal val cards = BrowseCardController(
        viewModelScope, dispatchers.io, dependencies.shelfRepository, dependencies.favoriteRepository,
        dependencies.downloadStateRepository, dependencies.downloadEnqueuer,
        // Cross-site results need download state across all sites.
    )
    internal val screen = SearchScreenStateFlow(
        initialRoute, viewModelScope, dispatchers, sites, session,
        SearchScreenStateDependencies(
            registry = siteRegistry,
            preferences = preferencesRepository,
            searchHistory = dependencies.searchHistoryRepository,
            subscriptions = dependencies.subscriptionRepository,
            history = dependencies.historyRepository,
            shelves = dependencies.shelfRepository,
            tagDictionary = dependencies.tagDictionary,
            cache = dependencies.mediaTagCacheRepository,
            overrides = dependencies.mediaAuthorOverrideRepository,
            dictionary = dependencies.tagDictionaryRepository,
            hasPrivateLibrary = privateLibrary != null,
            sessionStore = dependencies.sessionStore,
        ),
    )

    val uiState: StateFlow<SearchUiState> = screen.state
    val shelfPickerShelves: StateFlow<List<ShelfWithSummary>> get() = cards.shelves.shelves
    val inspectedShelfIds: StateFlow<Set<String>> get() = cards.shelves.inspectedShelfIds
    val favoriteKeys = cards.favoriteKeys
    val downloadStates = cards.downloadStates
    val actionMessage = cards.actionMessage

    init {
        val savedSearchId = initialRoute.savedSearchId
        if (!savedSearchId.isNullOrBlank()) {
            viewModelScope.launch {
                dependencies.subscriptionRepository.observeSavedSearch(savedSearchId).first()?.let { saved ->
                    history.applySavedSearch(
                        saved,
                        fromMode = if (initialRoute.crossSite) SearchMode.CROSS_SITE else SearchMode.SINGLE_SITE,
                    )
                }
            }
        } else if (!initialRoute.initialQuery.isNullOrBlank()) {
            viewModelScope.launch { submitSearch() }
        }
    }

    companion object {
        const val MAX_CONCURRENT_CROSS_SITE_SEARCHES: Int = 3
        const val MAX_HISTORY_CHIPS: Int = 30
        const val DISCOVERY_CACHE_TTL_MS: Long = 10L * 60_000L
        const val MAX_TRENDING_TAGS: Int = 12
        const val MAX_HOT_TAG_RANKING: Int = 10
        const val MAX_HOT_WORKS_RANKING: Int = 10

        val CROSS_SITE_SORTS: List<FeedSort> = listOf(
            FeedSort.RELEVANCE,
            FeedSort.NEWEST,
            FeedSort.OLDEST,
            FeedSort.VIEWS,
            FeedSort.LIKES,
            FeedSort.RATING,
            FeedSort.POPULAR,
            FeedSort.DURATION,
        )

        internal fun resolveNativeSearchSorts(plugin: SitePlugin?, scope: SearchScope): List<FeedSort> =
            nativeSearchSorts(plugin, scope)

        internal fun buildLocalFallbackSorts(primaryKind: MediaKind?, nativeSorts: List<FeedSort>): List<FeedSort> =
            localSearchFallbackSorts(primaryKind, nativeSorts)

        internal fun resolveCompatibleServerSort(nativeSorts: List<FeedSort>, requested: FeedSort): FeedSort =
            resolveSearchServerSort(nativeSorts, requested)
    }
}
