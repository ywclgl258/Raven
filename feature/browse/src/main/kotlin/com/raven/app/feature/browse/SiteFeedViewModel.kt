package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SiteFeedUiState(
    val site: SiteDescriptor? = null,
    val title: String = "",
    val subtitle: String? = null,
    val selectedSort: FeedSort = FeedSort.DEFAULT,
    val availableSorts: List<FeedSort> = emptyList(),
    val comicLanguage: ComicLanguage = ComicLanguage.ALL,
    val supportsLanguageFilter: Boolean = false,
    val canSubscribe: Boolean = false,
    val isSubscribed: Boolean = false,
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
    val filteredOutCount: Int = 0,
    val showLimitedTagBlockNotice: Boolean = false,
)

class SiteFeedViewModel(
    val route: RavenRoute.SiteFeed,
    siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    blockedTermsRepository: BlockedTermsRepository,
    historyRepository: HistoryRepository,
    shelfRepository: ShelfRepository,
    private val subscriptionRepository: SubscriptionRepository,
    @Suppress("UNUSED_PARAMETER") browsePositionRepository: BrowsePositionRepository,
    dispatchers: AppDispatchers,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    mediaTagCacheRepository: MediaTagCacheRepository? = null,
    tagDictionaryRepository: TagDictionaryRepository? = null,
    favoriteRepository: FavoriteRepository? = null,
    downloadStateRepository: DownloadStateRepository? = null,
    downloadEnqueuer: BrowseDownloadEnqueuer? = null,
) : ViewModel() {
    val siteId: SiteId? = runCatching { SiteId.of(route.siteId) }.getOrNull()
    val plugin: SitePlugin? = siteId?.let(siteRegistry::get)
    private val scope = SearchScope.entries.firstOrNull { it.name.equals(route.scope, ignoreCase = true) } ?: SearchScope.ALL
    private val querySlug = route.query?.trim()?.takeIf { it.isNotEmpty() }
    private val initialSort = route.sort?.let { name -> FeedSort.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
        ?: FeedSort.DEFAULT
    private val selectedSort = MutableStateFlow(initialSort)
    private val requests = SiteFeedRequests(route, plugin, siteId, scope, querySlug, tagDictionary)
    private val canSubscribe = querySlug != null && scope in setOf(SearchScope.TAG, SearchScope.AUTHOR, SearchScope.CHARACTER)
    private val supportsLanguage = plugin?.descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
    private val loader = SiteFeedLoader(
        viewModelScope, dispatchers, siteId, plugin, requests, preferencesRepository, blockedTermsRepository,
        BrowseFeedFiltering(mediaTagCacheRepository, dispatchers.io, tagDictionary), supportsLanguage,
        initialPage = (route.page ?: 1).coerceAtLeast(1), selectedSort = selectedSort,
    )
    private val cards = BrowseCardController(
        viewModelScope, dispatchers.io, shelfRepository, favoriteRepository, downloadStateRepository, downloadEnqueuer,
        fixedSiteId = siteId,
    )

    val shelfPickerShelves: StateFlow<List<ShelfWithSummary>> get() = cards.shelves.shelves
    val inspectedShelfIds: StateFlow<Set<String>> get() = cards.shelves.inspectedShelfIds
    val favoriteKeys = cards.favoriteKeys
    val downloadStates = cards.downloadStates
    val actionMessage = cards.actionMessage

    private val languageFlow = preferencesRepository.settings
        .map { if (supportsLanguage && siteId != null) it.languageFor(siteId) else ComicLanguage.ALL }
        .distinctUntilChanged()

    val uiState = SiteFeedStateFlow(route, siteId, plugin, scope, querySlug, canSubscribe, supportsLanguage, requests, tagDictionary)
        .observe(
            preferencesRepository.settings, selectedSort, loader.state, blockedTermsRepository, historyRepository,
            shelfRepository, subscriptionRepository, mediaTagCacheRepository, tagDictionaryRepository,
        ).stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000L),
            SiteFeedUiState(site = plugin?.descriptor, title = route.title ?: plugin?.descriptor?.displayName ?: route.siteId),
        )

    init {
        val targetSection = route.section?.trim()?.takeIf { it.isNotEmpty() && !it.equals("chapters", ignoreCase = true) }
        if (siteId != null && targetSection != null) {
            viewModelScope.launch { preferencesRepository.recordSectionOpen(siteId, targetSection) }
        }
        viewModelScope.launch {
            combine(selectedSort, languageFlow) { sort, language -> sort to language }
                .distinctUntilChanged()
                .collect { (sort, language) -> loader.load(sort, language, isRefresh = false) }
        }
    }

    fun selectSort(sort: FeedSort) {
        selectedSort.value = sort
    }

    fun selectLanguage(language: ComicLanguage) {
        val targetId = siteId ?: return
        viewModelScope.launch { preferencesRepository.setSiteLanguage(targetId, language) }
    }

    fun toggleSubscription() {
        val targetId = siteId ?: return
        val slug = querySlug ?: return
        if (!canSubscribe) return
        val label = route.title?.takeIf { it.isNotBlank() } ?: tagDictionary.displayLabel(slug, slug)
        val fallbackUrl = plugin?.descriptor?.baseUrl.orEmpty()
        viewModelScope.launch {
            subscriptionRepository.toggleSubscription(
                TagSubscription(siteId = targetId, slug = slug, label = label, url = fallbackUrl, scope = scope),
            )
        }
    }

    fun refresh() = loader.refresh()
    fun loadNextPage() = loader.loadNextPage()
    fun inspectShelfTarget(item: MediaItem?) = cards.shelves.inspectItem(item)
    fun toggleWatchLater(item: MediaItem) = cards.shelves.toggleWatchLater(item)
    fun setShelfMembership(shelfId: String, item: MediaItem, add: Boolean) = cards.shelves.setMembership(shelfId, item, add)
    fun createShelfAndAdd(name: String, item: MediaItem) = cards.shelves.createShelfAndAdd(name, item)
    fun toggleFavorite(item: MediaItem) { cards.media?.toggleFavorite(item) }
    fun downloadMedia(item: MediaItem) { cards.media?.download(item) }
    fun clearActionMessage() { cards.media?.clearMessage() }

    /** Kept for signature compatibility; SiteFeed does not restore scroll anchors so disk writes are skipped. */
    @Suppress("UNUSED_PARAMETER")
    fun saveBrowsePosition(workId: String, throughPage: Int = uiState.value.currentPage) = Unit
}
