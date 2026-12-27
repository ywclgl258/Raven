package com.raven.app.feature.browse

import com.raven.app.core.model.SiteSectionSpec
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDisplayText
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SubscriptionRepository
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
    val refinements: List<SiteSectionSpec> = emptyList(),
    val selectedSection: String? = null,
    val tabs: Boolean = false,
    val sortIndependent: Boolean = false,
    val selectedSort: FeedSort = FeedSort.DEFAULT,
    val availableSorts: List<FeedSort> = emptyList(),
    val comicLanguage: ComicLanguage = ComicLanguage.ALL,
    val supportsLanguageFilter: Boolean = false,
    val canSubscribe: Boolean = false,
    val isSubscribed: Boolean = false,
    val crossSiteSearchQuery: String? = null,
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
    val isIncognito: Boolean = false,
    val privateFeedEpoch: Long? = null,
    val watchLaterFeed: AccountWatchLaterFeed? = null,
    val folderSelectionExpired: Boolean = false,
)

class SiteFeedViewModel(
    val route: RavenRoute.SiteFeed,
    siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    historyRepository: HistoryRepository,
    shelfRepository: ShelfRepository,
    private val subscriptionRepository: SubscriptionRepository,
    dispatchers: AppDispatchers,
    dependencies: SiteFeedViewModelDependencies = SiteFeedViewModelDependencies(),
) : ViewModel() {
    private val tagDictionary = dependencies.tagDictionary
    private val sessionStore = dependencies.sessionStore
    val siteId: SiteId? = runCatching { SiteId.of(route.siteId) }.getOrNull()
    val plugin: SitePlugin? = siteId?.let(siteRegistry::get)
    // 路由里的 scope 只是「期望值」，必须按站点实际能力归一化：不支持 AUTHOR 的站点若原样透传，
    // 会退回关键词搜索却仍标成「作者」，标题与行为不一致（与 Search 页面的 resolveSearchScope 保持同一规则）。
    private val scope = plugin?.searchSource
        .resolveSearchScope(SearchScope.entries.firstOrNull { it.name.equals(route.scope, ignoreCase = true) } ?: SearchScope.ALL)
    private val querySlug = route.query?.trim()?.takeIf { it.isNotEmpty() }
    private val initialSort = route.sort?.let { name -> FeedSort.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
        ?: FeedSort.DEFAULT
    private val selectedSort = MutableStateFlow(initialSort)
    private val selectedSection = MutableStateFlow<String?>(null)
    private val requests = SiteFeedRequests(route, plugin, siteId, scope, querySlug, tagDictionary)
    private val canSubscribe = querySlug != null && scope in setOf(SearchScope.TAG, SearchScope.AUTHOR, SearchScope.CHARACTER)
    private val supportsLanguage = plugin?.descriptor?.run {
        hasCapability(SiteCapability.LANGUAGE_FILTER) &&
            (sections.none { it.groupTitle == "双语分类" } || requests.section?.groupTitle == "双语分类")
    } == true
    private val loader = SiteFeedLoader(
        viewModelScope, dispatchers, siteId, plugin, requests, preferencesRepository, supportsLanguage,
        initialPage = (route.page ?: 1).coerceAtLeast(1), selectedSort = selectedSort, selectedSection = selectedSection,
        sessionStore = sessionStore,
        pageCache = if (dependencies.pageCache != null || dependencies.snapshotStore != null) {
            SiteFeedCacheScope(
                cache = dependencies.pageCache,
                pluginVersion = siteId?.let(siteRegistry::version) ?: 0L,
                snapshotStore = dependencies.snapshotStore,
                privateLibrary = dependencies.privateLibrary,
            )
        } else null,
    )
    private val cards = BrowseCardController(
        viewModelScope, dispatchers.io, shelfRepository, dependencies.favoriteRepository,
        dependencies.downloadStateRepository, dependencies.downloadEnqueuer,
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

    private val loadKey = combine(selectedSort, languageFlow, sessionStore.browseEpochFlow(plugin), selectedSection, ::SiteFeedKey)
        .distinctUntilChanged()

    val uiState = SiteFeedStateFlow(
        route, siteId, plugin, scope, querySlug, canSubscribe, supportsLanguage, requests, tagDictionary, sessionStore,
    )
        .observe(
            preferencesRepository.settings, loadKey, loader.state, historyRepository,
            shelfRepository, subscriptionRepository, dependencies.tagDictionaryRepository,
        ).observeFeedRequests(
            loadKey,
            loader::loadIfNeeded, loader::stop,
        ).stateIn(
            viewModelScope,
            if (requests.requiresAuth) SharingStarted.WhileSubscribed(replayExpirationMillis = 0L)
            else SharingStarted.WhileSubscribed(5_000L),
            SiteFeedUiState(site = plugin?.descriptor, title = route.title ?: plugin?.descriptor?.displayName ?: route.siteId),
        )

    init {
        val targetSection = route.section?.trim()?.takeIf { it.isNotEmpty() && !it.equals("chapters", ignoreCase = true) }
        if (siteId != null && targetSection != null && requests.section?.accountList == null) {
            viewModelScope.launch { preferencesRepository.sites.recordSectionOpen(siteId, targetSection) }
        }
    }

    fun selectSection(id: String) {
        if (requests.refinements.none { it.id == id }) return
        val active = requests.resolveSection(selectedSection.value, selectedSort.value)
        if (requests.tabs) {
            selectedSection.value = id.takeUnless { it == requests.section?.id }
        } else {
            selectedSection.value = if (active?.id == id) "" else id
        }
    }

    fun selectSort(sort: FeedSort) {
        selectedSort.value = sort
    }

    fun selectLanguage(language: ComicLanguage) {
        val targetId = siteId ?: return
        viewModelScope.launch { preferencesRepository.sites.setSiteLanguage(targetId, language) }
    }

    fun toggleSubscription() {
        val targetId = siteId ?: return
        val slug = querySlug ?: return
        if (!canSubscribe) return
        val fallbackUrl = plugin?.descriptor?.baseUrl.orEmpty()
        viewModelScope.launch {
            val translateTags = preferencesRepository.currentSettings().translateTags
            val routeTitle = route.title?.takeIf { it.isNotBlank() }
            val rawTitle = routeTitle ?: if (scope == SearchScope.TAG && translateTags) {
                tagDictionary.displayLabel(slug, slug)
            } else {
                slug
            }
            val label = if (scope == SearchScope.TAG) {
                val translated = if (translateTags) tagDictionary.displayLabel(rawTitle, rawTitle) else rawTitle
                TagDisplayText.display(translated)
            } else {
                rawTitle
            }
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
    fun clearActionMessage(id: Long) { cards.media?.clearMessage(id) }

    /** Kept for signature compatibility; SiteFeed does not restore scroll anchors so disk writes are skipped. */
    @Suppress("UNUSED_PARAMETER")
    fun saveBrowsePosition(workId: String, throughPage: Int = uiState.value.currentPage) = Unit
}
