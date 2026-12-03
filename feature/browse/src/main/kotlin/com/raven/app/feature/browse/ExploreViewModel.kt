package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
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
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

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
    val availableSorts: List<FeedSort> = listOf(FeedSort.NEWEST),
    val supportedFilters: Set<AdvancedFilterField> = emptySet(),
    val directorySections: List<SiteSectionSpec> = emptyList(),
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
    val paginationErrorMessage: String? = null,
    val hasMore: Boolean = false,
    val currentPage: Int = 1,
    val pageTitle: String? = null,
    val filteredOutCount: Int = 0,
) {
    val selectedSectionSpec: SiteSectionSpec?
        get() = availableSections.firstOrNull { spec ->
            val matchSection = !filter.section.isNullOrBlank() && spec.id == filter.section
            val matchCategory = !filter.category.isNullOrBlank() && spec.category == filter.category
            matchSection || matchCategory
        }

    val hasActiveFilter: Boolean get() = !filter.isEmpty

    val activeFilterSummary: List<String>
        get() = buildList {
            selectedSectionSpec?.let { add(it.title) }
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
    preferencesRepository: PreferencesRepository,
    historyRepository: HistoryRepository,
    shelfRepository: ShelfRepository,
    dispatchers: AppDispatchers,
    tagDictionary: TagDictionary = TagDictionary.default,
    tagDictionaryRepository: TagDictionaryRepository? = null,
    favoriteRepository: FavoriteRepository? = null,
    downloadStateRepository: DownloadStateRepository? = null,
    downloadEnqueuer: BrowseDownloadEnqueuer? = null,
    privateLibrary: PrivateLibraryAccess? = null,
    private val sessionStore: SiteSessionStore? = null,
) : ViewModel() {
    private val sites = BrowseSiteSelection(siteRegistry, privateLibrary, preferencesRepository, viewModelScope)
    private val requests = ExploreFeedRequests()
    private val loader = ExploreFeedLoader(
        viewModelScope, dispatchers, siteRegistry, sites, requests, preferencesRepository, sessionStore,
    )
    private val filters = ExploreFilterEditor(viewModelScope, preferencesRepository, siteRegistry, requests)
    private val cards = BrowseCardController(
        viewModelScope, dispatchers.io, shelfRepository, favoriteRepository, downloadStateRepository, downloadEnqueuer,
        downloadSiteIds = combine(preferencesRepository.settings, sites.visibility) { settings, policy ->
            sites.resolve(settings.activeSiteId, policy)
        }.distinctUntilChanged(),
    )

    val shelfPickerShelves: StateFlow<List<ShelfWithSummary>> get() = cards.shelves.shelves
    val inspectedShelfIds: StateFlow<Set<String>> get() = cards.shelves.inspectedShelfIds
    val favoriteKeys = cards.favoriteKeys
    val downloadStates = cards.downloadStates
    val actionMessage = cards.actionMessage

    private val loadKeyFlow = combine(preferencesRepository.settings, sites.visibility) { settings, policy ->
        val siteId = sites.resolve(settings.activeSiteId, policy)
        val filter = requests.normalize(siteRegistry.get(siteId), settings.exploreFilterFor(siteId), settings.languageFor(siteId))
        siteId to filter
    }.distinctUntilChanged()
        .flatMapLatest { (siteId, filter) ->
            sessionStore.browseEpochFlow(siteRegistry.get(siteId)).map { ExploreLoadKey(siteId, filter, it) }
        }

    val uiState = ExploreFeedStateFlow(siteRegistry, sites, requests, tagDictionary, sessionStore)
        .observe(
            preferencesRepository.settings, loadKeyFlow, loader.state, historyRepository, shelfRepository, tagDictionaryRepository,
        ).observeFeedRequests(loadKeyFlow, loader::loadIfNeeded, loader::stop)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L, replayExpirationMillis = 0), ExploreUiState())

    fun selectSite(siteId: SiteId) = filters.selectSite(siteId)
    fun togglePinnedSite(siteId: SiteId) = sites.togglePinnedSite(siteId)
    fun reorderPinnedSites(siteIds: List<SiteId>) = sites.reorderPinnedSites(siteIds)
    fun setDynamicSiteSorting(enabled: Boolean) = sites.setDynamicSiteSorting(enabled)
    fun setStartupDefaultSiteId(siteId: SiteId?) = sites.setStartupDefaultSiteId(siteId)
    fun selectSection(section: SiteSectionSpec?, siteId: SiteId? = uiState.value.activeSite?.id) = filters.selectSection(siteId, section)
    fun selectSort(sort: FeedSort, siteId: SiteId? = uiState.value.activeSite?.id) = filters.selectSort(siteId, sort)
    fun selectLanguage(language: ComicLanguage, siteId: SiteId? = uiState.value.activeSite?.id) = filters.selectLanguage(siteId, language)
    fun applyAdvancedFilters(
        filters: AdvancedSearchFilters,
        language: ComicLanguage = ComicLanguage.ALL,
        siteId: SiteId? = uiState.value.activeSite?.id,
    ) = this.filters.applyAdvancedFilters(siteId, filters, language)
    fun resetAdvancedFilters(siteId: SiteId? = uiState.value.activeSite?.id) = filters.resetAdvancedFilters(siteId)
    fun setDateRange(publishedFrom: String?, publishedTo: String?, siteId: SiteId? = uiState.value.activeSite?.id) =
        filters.setDateRange(siteId, publishedFrom, publishedTo)
    fun clearFilters(siteId: SiteId? = uiState.value.activeSite?.id) = filters.clearFilters(siteId)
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
