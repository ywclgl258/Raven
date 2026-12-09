package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.raven.app.core.database.repository.observeSavedSearch

class SearchViewModel(
    initialRoute: RavenRoute.Search = RavenRoute.Search(),
    internal val siteRegistry: SiteRegistry,
    internal val preferencesRepository: PreferencesRepository,
    searchHistoryRepository: SearchHistoryRepository,
    subscriptionRepository: SubscriptionRepository,
    historyRepository: HistoryRepository,
    shelfRepository: ShelfRepository,
    internal val dispatchers: AppDispatchers,
    tagDictionary: TagDictionary = TagDictionary.default,
    mediaTagCacheRepository: MediaTagCacheRepository? = null,
    tagDictionaryRepository: TagDictionaryRepository? = null,
    mediaAuthorOverrideRepository: com.raven.app.core.database.repository.MediaAuthorOverrideRepository? = null,
    favoriteRepository: FavoriteRepository? = null,
    downloadStateRepository: DownloadStateRepository? = null,
    downloadEnqueuer: BrowseDownloadEnqueuer? = null,
    internal val privateLibrary: PrivateLibraryAccess? = null,
    sessionStore: SiteSessionStore? = null,
    networkConnected: StateFlow<Boolean>? = null,
) : ViewModel() {
    internal val browseSites = BrowseSiteSelection(siteRegistry, privateLibrary, preferencesRepository, viewModelScope)
    internal val sites = SearchSites(initialRoute, siteRegistry, browseSites, preferencesRepository, viewModelScope)
    internal val session = SearchSession(
        initialRoute, viewModelScope, dispatchers, siteRegistry, preferencesRepository, searchHistoryRepository,
        privateLibrary, sites, sessionStore, networkConnected,
    )
    internal val input = SearchInputEditor(session, siteRegistry, preferencesRepository, sites, viewModelScope)
    internal val history = SearchHistoryActions(
        viewModelScope, session, sites, siteRegistry, preferencesRepository, searchHistoryRepository, subscriptionRepository,
    )
    internal val cards = BrowseCardController(
        viewModelScope, dispatchers.io, shelfRepository, favoriteRepository, downloadStateRepository, downloadEnqueuer,
        // Cross-site results need download state across all sites.
    )
    internal val screen = SearchScreenStateFlow(
        initialRoute, viewModelScope, dispatchers, siteRegistry, preferencesRepository, searchHistoryRepository,
        subscriptionRepository, historyRepository, shelfRepository, tagDictionary,
        mediaTagCacheRepository, mediaAuthorOverrideRepository, tagDictionaryRepository, sites, session, hasPrivateLibrary = privateLibrary != null,
        sessionStore = sessionStore,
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
                subscriptionRepository.observeSavedSearch(savedSearchId).first()?.let { saved ->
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
