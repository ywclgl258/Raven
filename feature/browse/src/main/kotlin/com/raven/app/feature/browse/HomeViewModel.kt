package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.BlockedTermExcludeInjection
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Complete reactive UI state for [HomeScreen], adapting cleanly between
 * Netflix Cinema Home ([MediaKind.VIDEO]) and Frameless Masonry Home
 * ([MediaKind.COMIC] / [MediaKind.SERIAL_COMIC] / [MediaKind.PHOTO] / [MediaKind.AUDIO]).
 */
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
    val filteredOutCount: Int = 0,
    val showLimitedTagBlockNotice: Boolean = false,
) {
    val isVideoHome: Boolean
        get() = activeSite?.primaryKind == MediaKind.VIDEO

    val isAudioHome: Boolean
        get() = activeSite?.primaryKind == MediaKind.AUDIO

    val isGalleryHome: Boolean
        get() = activeSite?.primaryKind?.isGallery == true

    val usesCinemaLayout: Boolean
        get() = isVideoHome

    val isEmpty: Boolean
        get() = heroItems.isEmpty() && sections.isEmpty() && primaryItems.isEmpty()
}

private data class HomeFeedLoadState(
    val loadedKey: Pair<SiteId, ComicLanguage>? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
    val paginationErrorMessage: String? = null,
    val rawHeroItems: List<MediaItem> = emptyList(),
    val rawSections: List<FeedSection> = emptyList(),
    val rawPrimaryItems: List<MediaItem> = emptyList(),
    val paginationBaseRequest: FeedRequest? = null,
    val currentPage: Int = 1,
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    val fromCache: Boolean = false,
)

private data class ReadingProgressSnapshot(
    val raw: List<ReadingProgress>,
    val grouped: List<ReadingProgress>,
)

private data class SiteLocalContext(
    val blockedTerms: List<String>,
    val cachedTagsByKey: Map<String, List<TagRef>>,
    val watchProgress: List<WatchProgress>,
    val readingProgress: List<ReadingProgress>,
    val readingHistory: List<ReadingProgress>,
    val watchLaterKeys: Set<String>,
    val browsePosition: BrowsePosition?,
    val dictRevision: Long = 0L,
)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    private val blockedTermsRepository: BlockedTermsRepository,
    private val historyRepository: HistoryRepository,
    private val favoriteRepository: FavoriteRepository,
    private val shelfRepository: ShelfRepository,
    private val browsePositionRepository: BrowsePositionRepository,
    private val dispatchers: AppDispatchers,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    private val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    private val tagDictionaryRepository: TagDictionaryRepository? = null,
    downloadStateRepository: DownloadStateRepository? = null,
    downloadEnqueuer: BrowseDownloadEnqueuer? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
) : ViewModel() {

    private val allDescriptors: List<SiteDescriptor> = siteRegistry.allDescriptors()
    private val visibilityFlow = privateLibrary?.observe() ?: flowOf<PrivateLibraryVisibility?>(null)
    private fun visibleDescriptors(policy: PrivateLibraryVisibility? = privateLibrary?.snapshot(includeUnlocked = true)): List<SiteDescriptor> =
        if (policy == null) allDescriptors
        else allDescriptors.filter { policy.allowsSite(it.id) }.ifEmpty { allDescriptors }
    private val feedState = MutableStateFlow(HomeFeedLoadState())
    private val showSiteSwitchTutorial = MutableStateFlow(false)
    private val dismissedRestoreKey = MutableStateFlow<String?>(null)

    // Snapshot of the live settings so scroll-time calls can read `incognitoMode` synchronously
    // instead of resolving it after the debounce (which could belong to a different site).
    private val appSettingsSnapshot = MutableStateFlow(AppSettings())

    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var browsePositionJob: Job? = null
    private val shelfController = BrowseShelfController(
        shelfRepository = shelfRepository,
        scope = viewModelScope,
        ioDispatcher = dispatchers.io,
    )

    // Optional so JVM tests that only exercise feed loading keep working without new fakes.
    private val mediaActions: BrowseMediaActions? = if (downloadStateRepository != null && downloadEnqueuer != null) {
        BrowseMediaActions(
            favoriteRepository = favoriteRepository,
            downloadStateRepository = downloadStateRepository,
            enqueuer = downloadEnqueuer,
            scope = viewModelScope,
            ioDispatcher = dispatchers.io,
        )
    } else {
        null
    }

    val favoriteKeys: StateFlow<Set<String>> = (
        mediaActions?.favoriteKeysFlow()
            ?: flowOf(emptySet())
        ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptySet(),
    )

    val downloadStates: StateFlow<Map<String, MediaCardDownloadState>> =
        combine(preferencesRepository.settings, visibilityFlow) { settings, policy ->
            resolveActiveSiteId(settings.activeSiteId, policy)
        }
            .distinctUntilChanged()
            .flatMapLatest { siteId ->
                mediaActions?.downloadStatesFlow(siteId) ?: flowOf(emptyMap())
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = emptyMap(),
            )

    val actionMessage: StateFlow<String?> = mediaActions?.messages
        ?: MutableStateFlow<String?>(null).asStateFlow()

    val shelfPickerShelves: StateFlow<List<ShelfWithSummary>> get() = shelfController.shelves
    val inspectedShelfIds: StateFlow<Set<String>> get() = shelfController.inspectedShelfIds

    private val dictRevisionFlow = tagDictionaryRepository?.observeRevision() ?: flowOf(0L)

    private val resolvedSiteKeyFlow = combine(
        preferencesRepository.settings,
        visibilityFlow,
    ) { settings, policy ->
        val siteId = resolveActiveSiteId(settings.activeSiteId, policy)
        val descriptor = siteRegistry.get(siteId)?.descriptor
        val supportsLang = descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
        val language = if (supportsLang) settings.languageFor(siteId) else ComicLanguage.ALL
        siteId to language
    }.distinctUntilChanged()

    private val siteLocalContextFlow = resolvedSiteKeyFlow.flatMapLatest { (siteId, language) ->
        val cachedTagsFlow = mediaTagCacheRepository?.observeTagsBySite(siteId) ?: flowOf(emptyMap())
        // Raw rows keep chapter-level markers on feed cards; grouped rows surface one entry per work.
        val readingProgressFlow = combine(
            historyRepository.observeReadingProgressBySite(siteId),
            historyRepository.observeReadingHistoryBySite(siteId),
        ) { raw, grouped -> ReadingProgressSnapshot(raw = raw, grouped = grouped) }
        val baseFlow = combine(
            blockedTermsRepository.observeEffectiveTermsBySite(siteId),
            cachedTagsFlow,
            historyRepository.observeWatchProgressBySite(siteId),
            readingProgressFlow,
            shelfRepository.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
        ) { blockedTerms, cachedTags, watches, reading, watchLaterKeys ->
            SiteLocalContext(
                blockedTerms = blockedTerms,
                cachedTagsByKey = cachedTags,
                watchProgress = watches,
                readingProgress = reading.raw,
                readingHistory = reading.grouped,
                watchLaterKeys = watchLaterKeys,
                browsePosition = null,
            )
        }
        combine(
            baseFlow,
            browsePositionRepository.observe(homePositionKey(siteId, language)),
            dictRevisionFlow,
        ) { base, browsePos, dictRevision ->
            base.copy(browsePosition = browsePos, dictRevision = dictRevision)
        }
    }

    val uiState: StateFlow<HomeUiState> = combine(
        combine(preferencesRepository.settings, visibilityFlow) { settings, policy -> settings to policy },
        siteLocalContextFlow,
        feedState,
        showSiteSwitchTutorial,
        dismissedRestoreKey,
    ) { (settings, policy), local, network, tutorialVisible, dismissedKey ->
        val siteId = resolveActiveSiteId(settings.activeSiteId, policy)
        val plugin = siteRegistry.get(siteId)
        val descriptor = plugin?.descriptor
        val supportsLanguage = descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
        val effectiveLanguage = if (supportsLanguage) settings.languageFor(siteId) else ComicLanguage.ALL
        val translateTags = settings.translateTags
        val blockedEnabled = settings.blockedTermsEnabled
        val expectedKey = siteId to effectiveLanguage
        val isAligned = network.loadedKey == expectedKey

        val blocked = local.blockedTerms
        val cachedTags = local.cachedTagsByKey
        val isItemAllowed: (MediaItem) -> Boolean = { item ->
            ContentFilter.isAllowed(
                item = item,
                blockedTerms = blocked,
                tagDictionary = tagDictionary,
                extraTags = cachedTags[item.compositeKey].orEmpty(),
                enabled = blockedEnabled,
            )
        }

        val filteredPrimary = if (isAligned) {
            network.rawPrimaryItems
                .filter(isItemAllowed)
                .withLocalizedTags(tagDictionary, translateTags)
        } else {
            emptyList()
        }
        val filteredOutCount = if (isAligned) {
            (network.rawPrimaryItems.size - filteredPrimary.size).coerceAtLeast(0)
        } else {
            0
        }

        val filteredSections = if (isAligned) {
            val allowedSections = network.rawSections.mapNotNull { section ->
                val allowed = section.items
                    .filter(isItemAllowed)
                    .withLocalizedTags(tagDictionary, translateTags)
                if (allowed.isEmpty()) null else section.copy(items = allowed)
            }
            settings.sortSectionsByUsage(siteId, allowedSections) { it.id }
        } else {
            emptyList()
        }

        val rawHero = if (isAligned) {
            network.rawHeroItems
                .filter(isItemAllowed)
                .withLocalizedTags(tagDictionary, translateTags)
        } else {
            emptyList()
        }
        val effectiveHero = if (
            descriptor?.primaryKind == MediaKind.VIDEO &&
            rawHero.isEmpty()
        ) {
            filteredPrimary.take(5)
        } else {
            rawHero
        }

        val continueWatching = local.watchProgress
            .filter { !it.completed && it.positionMs > 0L }
            .filter { wp ->
                isItemAllowed(
                    MediaItem(
                        siteId = wp.siteId,
                        id = wp.mediaId,
                        url = wp.url,
                        kind = MediaKind.VIDEO,
                        title = wp.title,
                        coverUrl = wp.coverUrl,
                    ),
                )
            }
            .take(12)

        val continueReading = local.readingHistory
            // A finished chapter in a serial does not finish the work itself.
            .filter {
                it.currentPage > 0 &&
                    (it.seriesId != null || it.workId != it.mediaId || !it.completed)
            }
            .filter { rp ->
                isItemAllowed(
                    MediaItem(
                        siteId = rp.siteId,
                        id = rp.mediaId,
                        url = rp.url,
                        kind = rp.kind,
                        title = rp.workTitle,
                        coverUrl = rp.coverUrl,
                    ),
                )
            }
            .sortedByDescending { it.updatedAt }
            .take(CONTINUE_READING_LIMIT)

        val resumeReading = continueReading.firstOrNull()

        val watchProgressMap = local.watchProgress.associate { it.mediaId to it.progressFraction }
        val readingProgressMap = buildMap {
            // Exact chapter markers stay available for feed cards that still point at a chapter.
            local.readingProgress.forEach { put(it.mediaId, it.progressFraction) }
            // Work-level marker lets a series feed card reuse its latest chapter progress.
            local.readingHistory.forEach { put(it.workId, it.progressFraction) }
        }

        val posKey = homePositionKey(siteId, effectiveLanguage)
        val restored = local.browsePosition?.takeIf {
            it.throughPage > 1 && dismissedKey != posKey
        }

        val visibleSites = visibleDescriptors(policy)
        HomeUiState(
            activeSite = descriptor,
            allSites = settings.sortSitesByUsage(visibleSites) { it.id },
            pinnedSiteIds = settings.pinnedSiteIds,
            dynamicSiteSorting = settings.dynamicSiteSorting,
            siteOpenCounts = settings.siteOpenCounts,
            startupDefaultSiteId = settings.startupDefaultSiteId,
            comicLanguage = effectiveLanguage,
            supportsLanguageFilter = supportsLanguage,
            translateTags = translateTags,
            isLoading = !isAligned || network.isLoading,
            isRefreshing = isAligned && network.isRefreshing,
            isLoadingMore = isAligned && network.isLoadingMore,
            authGateRequired = isAligned && network.authGateRequired,
            errorMessage = if (isAligned) network.errorMessage else null,
            paginationErrorMessage = if (isAligned) network.paginationErrorMessage else null,
            heroItems = effectiveHero,
            sections = filteredSections,
            primaryItems = filteredPrimary,
            hasMore = isAligned && network.hasMore,
            currentPage = if (isAligned) network.currentPage else 1,
            continueWatching = continueWatching,
            resumeReading = resumeReading,
            continueReading = continueReading,
            watchProgressMap = watchProgressMap,
            readingProgressMap = readingProgressMap,
            watchLaterKeys = local.watchLaterKeys,
            showSiteSwitchTutorial = tutorialVisible,
            showHomeTutorial = !settings.hasSeenTutorial(FeatureTutorialIds.HOME_BROWSE),
            restoredPosition = restored,
            fromCache = isAligned && network.fromCache,
            filteredOutCount = filteredOutCount,
            showLimitedTagBlockNotice = shouldShowLimitedTagBlockNotice(
                descriptor = descriptor,
                blockedTermsEnabled = blockedEnabled,
                effectiveBlockedTerms = blocked,
            ),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HomeUiState(
            activeSite = allDescriptors.firstOrNull(),
            allSites = allDescriptors,
            isLoading = true,
        ),
    )

    init {
        observeActiveSiteAndLoad()
        observeAppSettingsSnapshot()
        evaluateFirstRunTutorial()
    }

    private fun observeAppSettingsSnapshot() {
        viewModelScope.launch {
            preferencesRepository.settings.collect { appSettingsSnapshot.value = it }
        }
    }

    private fun observeActiveSiteAndLoad() {
        viewModelScope.launch {
            resolvedSiteKeyFlow.collect { (siteId, language) ->
                triggerLoadHome(siteId = siteId, language = language, isRefresh = false)
            }
        }
    }

    private fun evaluateFirstRunTutorial() {
        viewModelScope.launch {
            val settings = preferencesRepository.settings.first()
            if (settings.siteSwitchTutorialSeen) return@launch
            val hasWatchHistory = historyRepository.observeWatchProgress(limit = 1).first().isNotEmpty()
            val hasReadingHistory = historyRepository.observeReadingProgress(limit = 1).first().isNotEmpty()
            val hasFavorites = favoriteRepository.observeAll().first().isNotEmpty()
            if (!hasWatchHistory && !hasReadingHistory && !hasFavorites) {
                val consumed = preferencesRepository.consumeSiteSwitchTutorial()
                if (consumed) {
                    showSiteSwitchTutorial.value = true
                }
            }
        }
    }

    fun selectSite(siteId: SiteId) {
        if (siteRegistry.get(siteId) == null) return
        showSiteSwitchTutorial.value = false
        viewModelScope.launch {
            preferencesRepository.selectActiveSiteAndRecordOpen(siteId)
        }
    }

    fun togglePinnedSite(siteId: SiteId) {        viewModelScope.launch {
            preferencesRepository.togglePinnedSite(siteId)
        }
    }

    /** Persists a manual reorder of the pinned sites (drag drop or accessibility move actions). */
    fun reorderPinnedSites(siteIds: List<SiteId>) {
        val known = allDescriptors.mapTo(HashSet()) { it.id }
        val sanitized = siteIds.filter { it in known }.distinct()
        if (sanitized.isEmpty()) return
        viewModelScope.launch {
            preferencesRepository.setPinnedSiteIds(sanitized)
        }
    }

    fun setDynamicSiteSorting(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setDynamicSiteSorting(enabled)
        }
    }

    fun setStartupDefaultSiteId(siteId: SiteId?) {
        if (siteId != null && siteRegistry.get(siteId) == null) return
        viewModelScope.launch {
            preferencesRepository.setStartupDefaultSiteId(siteId)
        }
    }

    fun selectComicLanguage(language: ComicLanguage) {
        viewModelScope.launch {
            val currentSiteId = resolveActiveSiteId(preferencesRepository.currentSettings().activeSiteId)
            preferencesRepository.setSiteLanguage(currentSiteId, language)
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val settings = preferencesRepository.currentSettings()
            val siteId = resolveActiveSiteId(settings.activeSiteId)
            val descriptor = siteRegistry.get(siteId)?.descriptor
            val supportsLang = descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
            val language = if (supportsLang) settings.languageFor(siteId) else ComicLanguage.ALL
            val hasExisting = feedState.value.loadedKey == (siteId to language) &&
                (feedState.value.rawPrimaryItems.isNotEmpty() || feedState.value.rawHeroItems.isNotEmpty())
            triggerLoadHome(
                siteId = siteId,
                language = language,
                isRefresh = hasExisting,
            )
        }
    }

    fun loadNextPage() {
        val snapshot = feedState.value
        val loadedKey = snapshot.loadedKey ?: return
        if (snapshot.isLoading || snapshot.isLoadingMore || snapshot.authGateRequired || !snapshot.hasMore) {
            return
        }
        val (siteId, language) = loadedKey
        val plugin = siteRegistry.get(siteId) ?: return
        val feedSource = plugin.feedSource ?: return

        paginateJob?.cancel()
        paginateJob = viewModelScope.launch {
            feedState.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
            val settings = preferencesRepository.currentSettings()
            val blockedEnabled = settings.blockedTermsEnabled
            val effectiveBlockedTerms = if (blockedEnabled) {
                withContext(dispatchers.io) {
                    runCatching {
                        blockedTermsRepository.observeEffectiveTermsBySite(siteId).first()
                    }.getOrDefault(emptyList())
                }
            } else {
                emptyList()
            }
            val baseRequest = snapshot.paginationBaseRequest ?: FeedRequest(
                siteId = siteId,
                section = "latest",
                sort = FeedSort.NEWEST,
                language = language,
            )
            var currentRaw = snapshot.rawPrimaryItems
            var currentPageNum = snapshot.currentPage
            var nextPageNumber = snapshot.nextPage ?: (snapshot.currentPage + 1)
            var nextCursor = snapshot.nextCursor
            var hasMore = snapshot.hasMore
            var extraSkips = 0
            var initialVisibleCount = -1

            try {
                while (true) {
                    val request = baseRequest.copy(
                        siteId = siteId,
                        language = language,
                        page = nextPageNumber,
                        cursor = nextCursor,
                        advancedFilters = if (blockedEnabled) {
                            BlockedTermExcludeInjection.apply(
                                baseRequest.advancedFilters,
                                effectiveBlockedTerms,
                                tagDictionary,
                            )
                        } else {
                            baseRequest.advancedFilters.copy(excludeTags = emptyList())
                        },
                    )
                    val page = withContext(dispatchers.io) { feedSource.loadFeed(request) }
                    val merged = mergeUniqueMediaItems(currentRaw, page.items)
                    val progressed = merged.size > currentRaw.size ||
                        (page.nextCursor != null && page.nextCursor != nextCursor)
                    val nextHasMore = page.hasMore && progressed
                    val cachedTags = loadCachedTags(siteId, merged)
                    if (initialVisibleCount < 0) {
                        initialVisibleCount = countAllowed(currentRaw, effectiveBlockedTerms, blockedEnabled, cachedTags)
                    }
                    val visibleAfter = countAllowed(merged, effectiveBlockedTerms, blockedEnabled, cachedTags)

                    currentRaw = merged
                    currentPageNum = nextPageNumber
                    nextPageNumber = page.nextPage ?: (currentPageNum + 1)
                    nextCursor = page.nextCursor
                    hasMore = nextHasMore

                    val pageFilteredEmpty = page.items.isNotEmpty() && visibleAfter <= initialVisibleCount
                    if (pageFilteredEmpty && hasMore && extraSkips < MAX_AUTO_SKIP_FILTERED_PAGES) {
                        extraSkips++
                        continue
                    }

                    feedState.update { state ->
                        if (state.loadedKey != loadedKey) return@update state
                        state.copy(
                            isLoadingMore = false,
                            paginationErrorMessage = null,
                            rawPrimaryItems = currentRaw,
                            currentPage = currentPageNum,
                            nextPage = page.nextPage,
                            nextCursor = nextCursor,
                            hasMore = hasMore,
                        )
                    }
                    break
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                feedState.update { state ->
                    if (state.loadedKey != loadedKey) return@update state
                    state.copy(
                        isLoadingMore = false,
                        rawPrimaryItems = currentRaw,
                        currentPage = currentPageNum,
                        nextCursor = nextCursor,
                        hasMore = hasMore,
                        paginationErrorMessage = error.toBrowseErrorMessage(),
                    )
                }
            }
        }
    }

    fun inspectShelfTarget(item: MediaItem?) = shelfController.inspectItem(item)

    fun toggleWatchLater(item: MediaItem) = shelfController.toggleWatchLater(item)

    fun toggleFavorite(item: MediaItem) {
        mediaActions?.toggleFavorite(item)
    }

    fun downloadMedia(item: MediaItem) {
        mediaActions?.download(item)
    }

    fun clearActionMessage() {
        mediaActions?.clearMessage()
    }

    fun setShelfMembership(shelfId: String, item: MediaItem, add: Boolean) =
        shelfController.setMembership(shelfId, item, add)

    fun createShelfAndAdd(name: String, item: MediaItem) =
        shelfController.createShelfAndAdd(name, item)

    fun dismissSiteSwitchTutorial() {
        showSiteSwitchTutorial.value = false
    }

    fun completeHomeTutorial() {
        viewModelScope.launch(dispatchers.io) {
            preferencesRepository.markTutorialSeen(FeatureTutorialIds.HOME_BROWSE)
        }
    }

    fun skipAllTutorials() {
        viewModelScope.launch(dispatchers.io) {
            preferencesRepository.markTutorialsSeen(FeatureTutorialIds.ALL)
        }
    }

    fun saveBrowsePosition(
        workId: String,
        throughPage: Int = feedState.value.currentPage,
        shelfId: String = "",
    ) {
        val cleanWorkId = workId.trim()
        if (cleanWorkId.isEmpty()) return
        // Incognito (global or per-site) pauses saving browse progress.
        val settings = appSettingsSnapshot.value
        val siteId = resolveActiveSiteId(settings.activeSiteId)
        if (settings.isIncognitoForSite(siteId)) return
        // Capture site + language at scroll time: waiting until the debounce fires lets a rapid
        // site switch pair this work id with the *new* site's key (cross-site contamination).
        val supportsLang = siteRegistry.get(siteId)?.descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
        val language = if (supportsLang) settings.languageFor(siteId) else ComicLanguage.ALL
        val key = homePositionKey(siteId, language)
        val clampedPage = throughPage.coerceAtLeast(1)
        // Never overwrite an active multi-page restored anchor while still browsing page 1.
        val existingRestored = uiState.value.restoredPosition
        if (clampedPage <= 1 && existingRestored != null && existingRestored.positionKey == key && existingRestored.throughPage > 1) {
            return
        }
        browsePositionJob?.cancel()
        browsePositionJob = viewModelScope.launch {
            delay(BROWSE_POSITION_DEBOUNCE_MS)
            browsePositionRepository.save(
                BrowsePosition(
                    positionKey = key,
                    siteId = siteId,
                    workId = cleanWorkId,
                    throughPage = clampedPage,
                    shelfId = shelfId,
                    updatedAt = 0L,
                ),
            )
        }
    }

    fun dismissRestoredPosition() {
        viewModelScope.launch {
            val settings = preferencesRepository.currentSettings()
            val siteId = resolveActiveSiteId(settings.activeSiteId)
            val supportsLang = siteRegistry.get(siteId)?.descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
            val language = if (supportsLang) settings.languageFor(siteId) else ComicLanguage.ALL
            dismissedRestoreKey.value = homePositionKey(siteId, language)
        }
    }

    private fun triggerLoadHome(
        siteId: SiteId,
        language: ComicLanguage,
        isRefresh: Boolean,
    ) {
        val key = siteId to language
        loadJob?.cancel()
        paginateJob?.cancel()
        loadJob = viewModelScope.launch {
            val plugin = siteRegistry.get(siteId)
            val feedSource = plugin?.feedSource
            if (plugin == null || feedSource == null) {
                feedState.value = HomeFeedLoadState(
                    loadedKey = key,
                    isLoading = false,
                    errorMessage = "当前站点不支持首页浏览",
                )
                return@launch
            }

            feedState.update { current ->
                if (isRefresh && current.loadedKey == key) {
                    current.copy(
                        isRefreshing = true,
                        isLoading = false,
                        errorMessage = null,
                        paginationErrorMessage = null,
                        // A cancelled paginate job never reaches its own reset, so clear it here.
                        isLoadingMore = false,
                    )
                } else {
                    HomeFeedLoadState(
                        loadedKey = key,
                        isLoading = true,
                    )
                }
            }

            try {
                if (plugin.authProvider.requiresAuthGate) {
                    val authState = withContext(dispatchers.io) {
                        plugin.authProvider.currentAuthState()
                    }
                    if (!authState.isAuthenticated) {
                        feedState.value = HomeFeedLoadState(
                            loadedKey = key,
                            isLoading = false,
                            isRefreshing = false,
                            authGateRequired = true,
                        )
                        return@launch
                    }
                }

                val settings = preferencesRepository.currentSettings()
                val blockedEnabled = settings.blockedTermsEnabled
                val effectiveBlockedTerms = if (blockedEnabled) {
                    withContext(dispatchers.io) {
                        runCatching {
                            blockedTermsRepository.observeEffectiveTermsBySite(siteId).first()
                        }.getOrDefault(emptyList())
                    }
                } else {
                    emptyList()
                }
                val homeExcludeTags = if (blockedEnabled) {
                    BlockedTermExcludeInjection.merge(
                        existingExcludeTags = emptyList(),
                        effectiveBlockedTerms = effectiveBlockedTerms,
                        tagDictionary = tagDictionary,
                    )
                } else {
                    emptyList()
                }
                val homeFeed = withContext(dispatchers.io) {
                    feedSource.loadHome(language, homeExcludeTags)
                }
                val primaryPage = homeFeed.primaryFeedPage
                var primaryItems = (
                    primaryPage?.items
                        ?: homeFeed.sections.lastOrNull { !it.isRanked }?.items
                        ?: emptyList()
                    ).distinctBy { it.compositeKey }
                val baseRequest = homeFeed.sections
                    .lastOrNull { !it.isRanked && it.seeAllRequest != null }
                    ?.seeAllRequest
                    ?: FeedRequest(
                        siteId = siteId,
                        section = "latest",
                        sort = FeedSort.NEWEST,
                        language = language,
                    )
                val injectedBaseRequest = baseRequest.copy(
                    advancedFilters = if (blockedEnabled) {
                        BlockedTermExcludeInjection.apply(
                            baseRequest.advancedFilters,
                            effectiveBlockedTerms,
                            tagDictionary,
                        )
                    } else {
                        baseRequest.advancedFilters
                    },
                )
                val heroItems = homeFeed.heroItems.distinctBy { it.compositeKey }
                var currentPageNum = 1
                var nextPageNum = primaryPage?.nextPage
                var nextCursor = primaryPage?.nextCursor
                var hasMore = primaryPage?.hasMore ?: false
                var autoSkipped = 0

                val usesCinema = plugin.descriptor.primaryKind == MediaKind.VIDEO
                while (primaryItems.isNotEmpty() && hasMore && autoSkipped < MAX_AUTO_SKIP_FILTERED_PAGES) {
                    val allCandidates = primaryItems + heroItems + homeFeed.sections.flatMap { it.items }
                    val cachedTags = loadCachedTags(siteId, allCandidates)
                    val visiblePrimary = countAllowed(primaryItems, effectiveBlockedTerms, blockedEnabled, cachedTags)
                    val visibleHero = if (usesCinema) {
                        countAllowed(heroItems, effectiveBlockedTerms, blockedEnabled, cachedTags)
                    } else {
                        0
                    }
                    val visibleSection = if (usesCinema) {
                        homeFeed.sections.sumOf { sec ->
                            countAllowed(sec.items, effectiveBlockedTerms, blockedEnabled, cachedTags)
                        }
                    } else {
                        0
                    }
                    if (visiblePrimary > 0 || visibleHero > 0 || visibleSection > 0) break
                    val pageToLoad = nextPageNum ?: (currentPageNum + 1)
                    val nextPage = withContext(dispatchers.io) {
                        feedSource.loadFeed(
                            injectedBaseRequest.copy(
                                siteId = siteId,
                                language = language,
                                page = pageToLoad,
                                cursor = nextCursor,
                            ),
                        )
                    }
                    val merged = mergeUniqueMediaItems(primaryItems, nextPage.items)
                    val progressed = merged.size > primaryItems.size ||
                        (nextPage.nextCursor != null && nextPage.nextCursor != nextCursor)
                    primaryItems = merged
                    currentPageNum = pageToLoad
                    nextPageNum = nextPage.nextPage
                    nextCursor = nextPage.nextCursor
                    hasMore = nextPage.hasMore && progressed
                    autoSkipped++
                }

                feedState.value = HomeFeedLoadState(
                    loadedKey = key,
                    isLoading = false,
                    isRefreshing = false,
                    authGateRequired = false,
                    rawHeroItems = heroItems,
                    rawSections = homeFeed.sections,
                    rawPrimaryItems = primaryItems,
                    paginationBaseRequest = injectedBaseRequest,
                    currentPage = currentPageNum,
                    nextPage = nextPageNum,
                    nextCursor = nextCursor,
                    hasMore = hasMore,
                    fromCache = homeFeed.fromCache,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                val isAuth = error.isAuthError()
                feedState.update { current ->
                    if (isRefresh && current.loadedKey == key && !isAuth) {
                        current.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = error.toBrowseErrorMessage(),
                        )
                    } else {
                        HomeFeedLoadState(
                            loadedKey = key,
                            isLoading = false,
                            isRefreshing = false,
                            authGateRequired = isAuth,
                            errorMessage = error.toBrowseErrorMessage(),
                        )
                    }
                }
            }
        }
    }

    private suspend fun loadCachedTags(
        siteId: SiteId,
        items: List<MediaItem>,
    ): Map<String, List<TagRef>> {
        val repo = mediaTagCacheRepository ?: return emptyMap()
        if (items.isEmpty()) return emptyMap()
        return runCatching {
            withContext(dispatchers.io) {
                repo.getTagsBySiteAndIds(siteId, items.map { it.id })
            }
        }.getOrDefault(emptyMap())
    }

    private fun countAllowed(
        items: List<MediaItem>,
        blockedTerms: Collection<String>,
        blockedEnabled: Boolean,
        cachedTags: Map<String, List<TagRef>>,
    ): Int = items.count { item ->
        ContentFilter.isAllowed(
            item = item,
            blockedTerms = blockedTerms,
            tagDictionary = tagDictionary,
            extraTags = cachedTags[item.compositeKey].orEmpty(),
            enabled = blockedEnabled,
        )
    }

    private fun resolveActiveSiteId(
        preferred: SiteId,
        policy: PrivateLibraryVisibility? = privateLibrary?.snapshot(includeUnlocked = true),
    ): SiteId {
        val visible = visibleDescriptors(policy)
        return if (siteRegistry.get(preferred) != null && policy?.allowsSite(preferred) != false) {
            preferred
        } else {
            visible.firstOrNull()?.id ?: preferred
        }
    }

    companion object {
        const val CONTINUE_READING_LIMIT: Int = 12

        fun homePositionKey(siteId: SiteId, language: ComicLanguage): String =
            "home:${siteId.value}:${language.name}"
    }
}
