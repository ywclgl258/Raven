package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Reactive state for the cinema and masonry layouts in [HomeScreen]. */
data class HomeUiState(
    val activeSite: SiteDescriptor? = null,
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
    val continueWatching: List<WatchProgress> = emptyList(),
    val resumeReading: ReadingProgress? = null,
    val continueReading: List<ReadingProgress> = emptyList(),
    val watchProgressMap: Map<String, Float> = emptyMap(),
    val readingProgressMap: Map<String, Float> = emptyMap(),
    val watchLaterKeys: Set<String> = emptySet(),
    val showSiteSwitchTutorial: Boolean = false,
    val showHomeTutorial: Boolean = false,
    val restoredPosition: BrowsePosition? = null,
    val fromCache: Boolean = false,
    val featuredSections: List<SiteSectionSpec> = emptyList(),
    val isIncognito: Boolean = false,
    val primaryFeedRequest: FeedRequest? = null,
    internal val connectionIssue: Boolean = false,
) {
    val isVideoHome: Boolean get() = activeSite?.primaryKind == MediaKind.VIDEO
    val isAudioHome: Boolean get() = activeSite?.primaryKind == MediaKind.AUDIO
    val isGalleryHome: Boolean get() = activeSite?.primaryKind?.isGallery == true
    val usesCinemaLayout: Boolean get() = isVideoHome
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
    tagDictionary: TagDictionary = TagDictionary.default,
    tagDictionaryRepository: TagDictionaryRepository? = null,
    downloadStateRepository: DownloadStateRepository? = null,
    downloadEnqueuer: BrowseDownloadEnqueuer? = null,
    privateLibrary: PrivateLibraryAccess? = null,
    private val sessionStore: SiteSessionStore? = null,
    discoveryHome: DiscoveryHomeFeed? = null,
    networkConnected: StateFlow<Boolean>? = null,
) : ViewModel() {
    private val sites = BrowseSiteSelection(siteRegistry, privateLibrary, preferencesRepository, viewModelScope)
    private val loader = HomeFeedLoader(
        viewModelScope, dispatchers, siteRegistry, sites, preferencesRepository, sessionStore, networkConnected,
    )
    private val positions = HomeBrowsePosition(viewModelScope, browsePositionRepository)
    private val showSiteSwitchTutorial = MutableStateFlow(false)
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

    private val siteKeyFlow = combine(preferencesRepository.settings, sites.visibility) { settings, policy ->
        val siteId = sites.resolve(settings.activeSiteId, policy)
        siteId to siteRegistry.homeLanguage(siteId, settings)
    }.distinctUntilChanged()
        .flatMapLatest { (siteId, language) ->
            sessionStore.browseEpochFlow(siteRegistry.get(siteId)).map { HomeFeedKey(siteId, language, it) }
        }

    val uiState = HomeFeedStateFlow(siteRegistry, sites, tagDictionary, sessionStore)
        .observe(
            preferencesRepository.settings, siteKeyFlow, loader.state, showSiteSwitchTutorial, positions.dismissedKeys,
            historyRepository, shelfRepository, browsePositionRepository, tagDictionaryRepository,
        ).observeFeedRequests(siteKeyFlow, loader::loadIfNeeded, loader::stop)
        .onEach { state ->
            val publicVisibility = privateLibrary?.snapshot(includeUnlocked = false)
            if (privateLibrary == null || publicVisibility != null) discoveryHome?.publish(state, publicVisibility)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), HomeUiState())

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
        viewModelScope.launch { preferencesRepository.sites.selectActiveSiteAndRecordOpen(siteId) }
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
        const val CONTINUE_READING_LIMIT: Int = 12

        fun homePositionKey(siteId: SiteId, language: ComicLanguage): String =
            "home:${siteId.value}:${language.name}"
    }
}
