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

class SearchViewModel(
    initialRoute: RavenRoute.Search = RavenRoute.Search(),
    private val siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    searchHistoryRepository: SearchHistoryRepository,
    subscriptionRepository: SubscriptionRepository,
    historyRepository: HistoryRepository,
    shelfRepository: ShelfRepository,
    private val dispatchers: AppDispatchers,
    tagDictionary: TagDictionary = TagDictionary.default,
    mediaTagCacheRepository: MediaTagCacheRepository? = null,
    tagDictionaryRepository: TagDictionaryRepository? = null,
    mediaAuthorOverrideRepository: com.raven.app.core.database.repository.MediaAuthorOverrideRepository? = null,
    favoriteRepository: FavoriteRepository? = null,
    downloadStateRepository: DownloadStateRepository? = null,
    downloadEnqueuer: BrowseDownloadEnqueuer? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
    sessionStore: SiteSessionStore? = null,
    networkConnected: StateFlow<Boolean>? = null,
) : ViewModel() {
    private val browseSites = BrowseSiteSelection(siteRegistry, privateLibrary, preferencesRepository, viewModelScope)
    private val sites = SearchSites(initialRoute, siteRegistry, browseSites, preferencesRepository, viewModelScope)
    private val session = SearchSession(
        initialRoute, viewModelScope, dispatchers, siteRegistry, preferencesRepository, searchHistoryRepository,
        privateLibrary, sites, sessionStore, networkConnected,
    )
    private val input = SearchInputEditor(session, siteRegistry, preferencesRepository, sites, viewModelScope)
    private val history = SearchHistoryActions(
        viewModelScope, session, sites, siteRegistry, preferencesRepository, searchHistoryRepository, subscriptionRepository,
    )
    private val cards = BrowseCardController(
        viewModelScope, dispatchers.io, shelfRepository, favoriteRepository, downloadStateRepository, downloadEnqueuer,
        // Cross-site results need download state across all sites.
    )
    private val screen = SearchScreenStateFlow(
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

    internal fun cachedDiscoverySiteIdsForTest(): Set<SiteId> = screen.discovery.cachedSiteIdsForTest()

    fun getPlugin(siteId: SiteId): SitePlugin? = siteRegistry.get(siteId)
    fun setMode(mode: SearchMode) = input.setMode(mode) { uiState.value.activeSite?.id }
    fun selectActiveSite(siteId: SiteId) = input.selectActiveSite(siteId)
    fun togglePinnedSite(siteId: SiteId) = browseSites.togglePinnedSite(siteId)
    fun reorderPinnedSites(siteIds: List<SiteId>) = browseSites.reorderPinnedSites(siteIds)
    fun setDynamicSiteSorting(enabled: Boolean) = browseSites.setDynamicSiteSorting(enabled)
    fun setStartupDefaultSiteId(siteId: SiteId?) = browseSites.setStartupDefaultSiteId(siteId)

    fun updateQuery(newQuery: String) = input.updateQuery(newQuery)
    fun clearQuery() = input.clearQuery { uiState.value.activeSite?.id }
    fun applyTagSuggestion(suggestion: TagSuggestion, autoSubmit: Boolean = false) = input.applyTagSuggestion(suggestion, autoSubmit)
    fun selectScope(scope: SearchScope) = input.selectScope(scope)
    fun selectSort(sort: FeedSort) = input.selectSort(sort)
    fun applyAdvancedFilters(filters: AdvancedSearchFilters, language: ComicLanguage, autoSubmit: Boolean = true) =
        input.applyAdvancedFilters(filters, language, autoSubmit)
    fun clearAdvancedFilters(autoSubmit: Boolean = false) = input.clearAdvancedFilters(autoSubmit)
    fun setDateRange(publishedFrom: String?, publishedTo: String?) = input.setDateRange(publishedFrom, publishedTo)
    fun toggleCrossSiteResultFilter(siteId: SiteId) = input.toggleCrossSiteResultFilter(siteId)

    fun toggleCrossSearchSite(siteId: SiteId) = sites.toggleCrossSearchSite(siteId)
    fun selectAllCrossSearchSites() = sites.selectAllCrossSearchSites()
    fun toggleCrossSearchSitesByKind(kind: MediaKind) = sites.toggleCrossSearchSitesByKind(kind)
    fun applyCrossSearchSites(siteIds: Collection<SiteId>) = sites.applyCrossSearchSites(siteIds)

    fun selectHistoryEntry(entry: SearchHistoryEntry) = history.selectHistoryEntry(entry)
    fun removeHistoryEntry(entry: SearchHistoryEntry) = history.removeHistoryEntry(entry)
    fun clearSiteHistory(siteId: SiteId) = history.clearSiteHistory(siteId)
    fun saveCurrentSearch(rawName: String) = history.saveCurrentSearch(rawName)
    fun dismissSavedSearchNotice() = history.dismissSavedSearchNotice()
    fun applySavedSearch(savedSearch: SavedSearch, fromMode: SearchMode = session.input.value.mode) =
        history.applySavedSearch(savedSearch, fromMode)
    fun deleteSavedSearch(id: String) = history.deleteSavedSearch(id)

    fun completeSearchTutorial() {
        viewModelScope.launch(dispatchers.io) { preferencesRepository.markTutorialSeen(FeatureTutorialIds.SEARCH_DISCOVER) }
    }

    fun skipAllTutorials() {
        viewModelScope.launch(dispatchers.io) { preferencesRepository.markTutorialsSeen(FeatureTutorialIds.ALL) }
    }

    fun inspectShelfTarget(item: MediaItem?) = cards.shelves.inspectItem(item)
    fun toggleWatchLater(item: MediaItem) = cards.shelves.toggleWatchLater(item)
    fun setShelfMembership(shelfId: String, item: MediaItem, add: Boolean) = cards.shelves.setMembership(shelfId, item, add)
    fun createShelfAndAdd(name: String, item: MediaItem) = cards.shelves.createShelfAndAdd(name, item)
    fun toggleFavorite(item: MediaItem) { cards.media?.toggleFavorite(item) }
    fun downloadMedia(item: MediaItem) { cards.media?.download(item) }
    fun clearActionMessage(id: Long) { cards.media?.clearMessage(id) }

    fun submitSearch(
        overrideMode: SearchMode? = null,
        overrideSingleSiteId: SiteId? = null,
        overrideCrossSiteIds: List<SiteId>? = null,
    ) = session.submit(overrideMode, overrideSingleSiteId, overrideCrossSiteIds)

    fun loadNextSingleSitePage() = session.loadNextSingleSitePage()
    fun retryCrossSite(siteId: SiteId) = session.retryCrossSite(siteId)
    fun loadMoreCrossSite(siteId: SiteId) = session.loadMoreCrossSite(siteId)

    /** Resolve public links and hide private-site previews while the private library is locked. */
    fun resolveOpenLinkPreview(rawText: String): OpenLinkPreview? {
        val preview = siteRegistry.resolveOpenLinkPreview(rawText) ?: return null
        val policy = browseSites.policy()
        if (privateLibrary != null && policy?.allowsSite(preview.siteId) != true) return null
        return preview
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
