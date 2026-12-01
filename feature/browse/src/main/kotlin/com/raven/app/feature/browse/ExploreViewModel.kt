package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.BlockedTermExcludeInjection
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.model.ExploreFilterState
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
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.workId
import com.raven.app.core.sitespi.SitePlugin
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Reactive UI state for [ExploreScreen].
 */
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
    val showLimitedTagBlockNotice: Boolean = false,
) {
    val selectedSectionSpec: SiteSectionSpec?
        get() = availableSections.firstOrNull { spec ->
            val matchSection = !filter.section.isNullOrBlank() && spec.id == filter.section
            val matchCategory = !filter.category.isNullOrBlank() && spec.category == filter.category
            matchSection || matchCategory
        }

    val hasActiveFilter: Boolean
        get() = !filter.isEmpty

    val activeFilterSummary: List<String>
        get() = buildList {
            selectedSectionSpec?.let { add(it.title) }
                ?: filter.category?.takeIf { it.isNotBlank() }?.let { add(it) }
                ?: filter.section?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (filter.sort != FeedSort.DEFAULT) {
                add(filter.sort.displayLabel())
            }
            if (supportsLanguageFilter && filter.language != ComicLanguage.ALL) {
                add(
                    when (filter.language) {
                        ComicLanguage.ALL -> "全部"
                        ComicLanguage.CHINESE -> "中文"
                        ComicLanguage.JAPANESE -> "日文"
                        ComicLanguage.CHINESE_AND_JAPANESE -> "中＋日"
                    },
                )
            }
            if (!filter.advancedFilters.isEmpty) {
                add("高级筛选")
            }
        }
}

private data class ExploreLoadKey(
    val siteId: SiteId,
    val filter: ExploreFilterState,
)

private data class ExploreLoadState(
    val loadedKey: ExploreLoadKey? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
    val paginationErrorMessage: String? = null,
    val rawItems: List<MediaItem> = emptyList(),
    val currentPage: Int = 1,
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    val pageTitle: String? = null,
)

private data class ExploreLocalContext(
    val blockedTerms: List<String>,
    val cachedTagsByKey: Map<String, List<TagRef>>,
    val watchProgressMap: Map<String, Float>,
    val readingProgressMap: Map<String, Float>,
    val watchLaterKeys: Set<String>,
    val dictRevision: Long = 0L,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreViewModel(
    private val siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    private val blockedTermsRepository: BlockedTermsRepository,
    private val historyRepository: HistoryRepository,
    private val shelfRepository: ShelfRepository,
    private val browsePositionRepository: BrowsePositionRepository,
    private val dispatchers: AppDispatchers,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    private val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    private val tagDictionaryRepository: TagDictionaryRepository? = null,
    favoriteRepository: FavoriteRepository? = null,
    downloadStateRepository: DownloadStateRepository? = null,
    downloadEnqueuer: BrowseDownloadEnqueuer? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
) : ViewModel() {

    private val allDescriptors: List<SiteDescriptor> = siteRegistry.allDescriptors()
    private val visibilityFlow = privateLibrary?.observe() ?: flowOf<PrivateLibraryVisibility?>(null)
    private fun visibleDescriptors(policy: PrivateLibraryVisibility? = privateLibrary?.snapshot(includeUnlocked = true)): List<SiteDescriptor> =
        if (policy == null && privateLibrary != null) emptyList()
        else allDescriptors.filter { policy?.allowsSite(it.id) != false }
    private val loadState = MutableStateFlow(ExploreLoadState())
    private val filterEditMutex = Mutex()
    // Live settings snapshot so scroll-time persistence can read `incognitoMode` / `activeSiteId`
    // synchronously rather than resolving them after the debounce.
    private val latestSettings = MutableStateFlow(AppSettings())

    /** Optional so existing JVM tests without download fakes keep constructing successfully. */
    private val mediaActions: BrowseMediaActions? =
        if (favoriteRepository != null && downloadStateRepository != null && downloadEnqueuer != null) {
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
        mediaActions?.favoriteKeysFlow() ?: flowOf(emptySet())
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

    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var browsePositionJob: Job? = null
    private val shelfController = BrowseShelfController(
        shelfRepository = shelfRepository,
        scope = viewModelScope,
        ioDispatcher = dispatchers.io,
    )

    val shelfPickerShelves: StateFlow<List<ShelfWithSummary>> get() = shelfController.shelves
    val inspectedShelfIds: StateFlow<Set<String>> get() = shelfController.inspectedShelfIds

    private val dictRevisionFlow = tagDictionaryRepository?.observeRevision() ?: flowOf(0L)

    private val loadKeyFlow = combine(
        preferencesRepository.settings,
        visibilityFlow,
    ) { settings, policy ->
        val siteId = resolveActiveSiteId(settings.activeSiteId, policy)
        val plugin = siteRegistry.get(siteId)
        val normalizedFilter = normalizeFilterForPlugin(
            plugin = plugin,
            stored = settings.exploreFilterFor(siteId),
            siteLanguage = settings.languageFor(siteId),
        )
        ExploreLoadKey(siteId = siteId, filter = normalizedFilter)
    }.distinctUntilChanged()

    private val localContextFlow = loadKeyFlow
        .map { it.siteId }
        .distinctUntilChanged()
        .flatMapLatest { siteId ->
            val cachedTagsFlow = mediaTagCacheRepository?.observeTagsBySite(siteId) ?: flowOf(emptyMap())
            val readingMapFlow = combine(
                historyRepository.observeReadingProgressBySite(siteId),
                historyRepository.observeReadingHistoryBySite(siteId),
            ) { raw, grouped ->
                buildMap {
                    raw.forEach { put(it.mediaId, it.progressFraction) }
                    grouped.forEach { put(it.workId, it.progressFraction) }
                }
            }
            val base = combine(
                blockedTermsRepository.observeEffectiveTermsBySite(siteId),
                cachedTagsFlow,
                historyRepository.observeWatchProgressBySite(siteId),
                readingMapFlow,
                shelfRepository.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
            ) { blocked, cachedTags, watches, readingMap, watchLater ->
                ExploreLocalContext(
                    blockedTerms = blocked,
                    cachedTagsByKey = cachedTags,
                    watchProgressMap = watches.associate { it.mediaId to it.progressFraction },
                    readingProgressMap = readingMap,
                    watchLaterKeys = watchLater,
                )
            }
            combine(base, dictRevisionFlow) { ctx, rev -> ctx.copy(dictRevision = rev) }
        }

    val uiState: StateFlow<ExploreUiState> = combine(
        preferencesRepository.settings,
        visibilityFlow,
        loadKeyFlow,
        localContextFlow,
        loadState,
    ) { settings, policy, key, local, network ->
        if (key.siteId.isGlobal || policy?.allowsSite(key.siteId) == false) {
            return@combine ExploreUiState(isLoading = false, errorMessage = "当前没有可见站点")
        }
        val plugin = siteRegistry.get(key.siteId)
        val descriptor = plugin?.descriptor
        val supportsLang = descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
        val blockedEnabled = settings.blockedTermsEnabled
        val declaredFeedSections = descriptor?.sections?.filterNot { it.isDirectory }.orEmpty()
        val feedSections = settings.sortSectionsByUsage(
            key.siteId,
            declaredFeedSections,
        ) { it.id }
        val directorySections = settings.sortSectionsByUsage(
            key.siteId,
            buildDirectorySections(plugin),
        ) { it.id }
        val requestedSectionSpec = declaredFeedSections.firstOrNull { spec ->
            !key.filter.section.isNullOrBlank() && spec.id == key.filter.section
        } ?: declaredFeedSections.firstOrNull()
        // Only used for `supportedSorts`; blocked terms are irrelevant here (no network call).
        val request = buildFeedRequest(
            plugin = plugin,
            siteId = key.siteId,
            filter = key.filter,
            page = 1,
            cursor = null,
            effectiveBlockedTerms = emptyList(),
        )
        val availableSorts = plugin?.feedSource?.supportedSorts(request)
            ?.takeIf { it.isNotEmpty() }
            ?: descriptor?.feedSorts?.takeIf { it.isNotEmpty() }
            ?: listOf(FeedSort.NEWEST)

        val selectedSpec = feedSections.firstOrNull { spec ->
            (!key.filter.section.isNullOrBlank() && spec.id == key.filter.section) ||
                (!key.filter.category.isNullOrBlank() && spec.category == key.filter.category)
        }
        val effectiveKind = selectedSpec?.mediaKind ?: descriptor?.primaryKind ?: MediaKind.VIDEO
        val aligned = network.loadedKey == key
        val filteredItems = if (aligned) {
            val adv = key.filter.advancedFilters
            network.rawItems
                .filter { item ->
                    ContentFilter.isAllowed(
                        item = item,
                        blockedTerms = local.blockedTerms,
                        tagDictionary = tagDictionary,
                        extraTags = local.cachedTagsByKey[item.compositeKey].orEmpty(),
                        enabled = blockedEnabled,
                    ) && MediaDateParser.matchesDateRange(
                        dateLabel = item.dateLabel,
                        publishedFrom = adv.publishedFrom,
                        publishedTo = adv.publishedTo,
                    )
                }
                .withLocalizedTags(tagDictionary, settings.translateTags)
        } else {
            emptyList()
        }
        val filteredOutCount = if (aligned) {
            (network.rawItems.size - filteredItems.size).coerceAtLeast(0)
        } else {
            0
        }

        val visibleSites = visibleDescriptors(policy)
        val supportsAdv = descriptor?.hasCapability(SiteCapability.ADVANCED_SEARCH) == true ||
            descriptor?.supportedFilters.orEmpty().isNotEmpty()
        ExploreUiState(
            activeSite = descriptor,
            allSites = settings.sortSitesByUsage(visibleSites) { it.id },
            pinnedSiteIds = settings.pinnedSiteIds,
            dynamicSiteSorting = settings.dynamicSiteSorting,
            siteOpenCounts = settings.siteOpenCounts,
            startupDefaultSiteId = settings.startupDefaultSiteId,
            filter = key.filter,
            requestedSectionSpec = requestedSectionSpec,
            availableSections = feedSections,
            availableSorts = availableSorts,
            supportedFilters = descriptor?.supportedFilters.orEmpty(),
            directorySections = directorySections,
            supportsLanguageFilter = supportsLang,
            supportsAdvancedFilters = supportsAdv,
            effectiveMediaKind = effectiveKind,
            items = filteredItems,
            watchProgressMap = local.watchProgressMap,
            readingProgressMap = local.readingProgressMap,
            watchLaterKeys = local.watchLaterKeys,
            isLoading = !aligned || network.isLoading,
            isRefreshing = aligned && network.isRefreshing,
            isLoadingMore = aligned && network.isLoadingMore,
            authGateRequired = aligned && network.authGateRequired,
            errorMessage = if (aligned) network.errorMessage else null,
            paginationErrorMessage = if (aligned) network.paginationErrorMessage else null,
            hasMore = aligned && network.hasMore,
            currentPage = if (aligned) network.currentPage else 1,
            pageTitle = if (aligned) network.pageTitle else null,
            filteredOutCount = filteredOutCount,
            showLimitedTagBlockNotice = shouldShowLimitedTagBlockNotice(
                descriptor = descriptor,
                blockedTermsEnabled = blockedEnabled,
                effectiveBlockedTerms = local.blockedTerms,
            ),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L, replayExpirationMillis = 0),
        initialValue = ExploreUiState(
            isLoading = true,
        ),
    )

    init {
        viewModelScope.launch {
            loadKeyFlow.collect { key ->
                triggerLoad(key = key, isRefresh = false)
            }
        }
        viewModelScope.launch {
            preferencesRepository.settings.collect { latestSettings.value = it }
        }
    }

    fun selectSite(siteId: SiteId) {
        if (siteRegistry.get(siteId) == null) return
        viewModelScope.launch {
            filterEditMutex.withLock {
                preferencesRepository.selectActiveSiteAndRecordOpen(siteId)
            }
        }
    }

    fun togglePinnedSite(siteId: SiteId) {
        viewModelScope.launch {
            preferencesRepository.togglePinnedSite(siteId)
        }
    }

    /** Persists a manual reorder of the pinned sites. */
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

    fun selectSection(section: SiteSectionSpec?) {
        mutateActiveFilter(recordedSectionId = section?.id) { current ->
            val siteId = resolveActiveSiteId(latestSettings.value.activeSiteId)
            val plugin = siteRegistry.get(siteId)
            val candidate = current.copy(
                section = section?.id,
                category = section?.category?.takeIf { it.isNotBlank() },
                sort = FeedSort.DEFAULT,
            )
            val supportedSorts = supportedSortsFor(plugin, siteId, candidate)
            val resolvedSort = when {
                section == null -> FeedSort.DEFAULT
                current.sort != FeedSort.DEFAULT && current.sort in supportedSorts -> current.sort
                else -> section.defaultSort
            }
            candidate.copy(sort = resolvedSort)
        }
    }

    fun selectSort(sort: FeedSort) {
        mutateActiveFilter { current -> current.copy(sort = sort) }
    }

    fun selectLanguage(language: ComicLanguage) {
        mutateActiveFilter(alsoSetLanguage = language) { current ->
            current.copy(language = language)
        }
    }

    fun applyAdvancedFilters(filters: AdvancedSearchFilters, language: ComicLanguage = ComicLanguage.ALL) {
        mutateActiveFilter(alsoSetLanguage = language) { current ->
            current.copy(advancedFilters = filters, language = language)
        }
    }

    fun resetAdvancedFilters() {
        mutateActiveFilter { current ->
            current.copy(advancedFilters = AdvancedSearchFilters())
        }
    }

    fun setDateRange(publishedFrom: String?, publishedTo: String?) {
        val cleanFrom = publishedFrom?.trim()?.takeIf { it.isNotEmpty() }
        val cleanTo = publishedTo?.trim()?.takeIf { it.isNotEmpty() }
        mutateActiveFilter { current ->
            current.copy(
                advancedFilters = current.advancedFilters.copy(
                    publishedFrom = cleanFrom,
                    publishedTo = cleanTo,
                ),
            )
        }
    }

    fun clearFilters() {
        viewModelScope.launch {
            filterEditMutex.withLock {
                val settings = preferencesRepository.currentSettings()
                val siteId = resolveActiveSiteId(settings.activeSiteId)
                val supportsLang = siteRegistry.get(siteId)?.descriptor
                    ?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true
                if (supportsLang && settings.languageFor(siteId) != ComicLanguage.ALL) {
                    preferencesRepository.setSiteLanguage(siteId, ComicLanguage.ALL)
                }
                preferencesRepository.setSiteExploreFilter(siteId, null)
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val settings = preferencesRepository.currentSettings()
            val siteId = resolveActiveSiteId(settings.activeSiteId)
            val plugin = siteRegistry.get(siteId)
            val normalized = normalizeFilterForPlugin(
                plugin = plugin,
                stored = settings.exploreFilterFor(siteId),
                siteLanguage = settings.languageFor(siteId),
            )
            val key = ExploreLoadKey(siteId = siteId, filter = normalized)
            val hasExisting = loadState.value.loadedKey == key && loadState.value.rawItems.isNotEmpty()
            triggerLoad(key = key, isRefresh = hasExisting)
        }
    }

    private fun mutateActiveFilter(
        alsoSetLanguage: ComicLanguage? = null,
        recordedSectionId: String? = null,
        transform: (ExploreFilterState) -> ExploreFilterState,
    ) {
        viewModelScope.launch {
            filterEditMutex.withLock {
                val settings = preferencesRepository.currentSettings()
                val siteId = resolveActiveSiteId(settings.activeSiteId)
                if (siteId.isGlobal) return@withLock
                val current = settings.exploreFilterFor(siteId)
                val next = transform(current)
                if (alsoSetLanguage != null) {
                    preferencesRepository.setSiteLanguage(siteId, alsoSetLanguage)
                }
                preferencesRepository.setSiteExploreFilterAndRecordSection(
                    siteId = siteId,
                    filter = next.takeUnless { it.isEmpty },
                    recordedSectionId = recordedSectionId,
                )
            }
        }
    }

    fun loadNextPage() {
        val snapshot = loadState.value
        val key = snapshot.loadedKey ?: return
        if (visibleDescriptors().none { it.id == key.siteId }) return
        if (snapshot.isLoading || snapshot.isLoadingMore || snapshot.authGateRequired || !snapshot.hasMore) {
            return
        }
        val plugin = siteRegistry.get(key.siteId) ?: return
        val feedSource = plugin.feedSource ?: return

        paginateJob?.cancel()
        paginateJob = viewModelScope.launch {
            loadState.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
            val settings = preferencesRepository.currentSettings()
            val blockedEnabled = settings.blockedTermsEnabled
            val effectiveBlockedTerms = if (blockedEnabled) {
                withContext(dispatchers.io) {
                    runCatching {
                        blockedTermsRepository.observeEffectiveTermsBySite(key.siteId).first()
                    }.getOrDefault(emptyList())
                }
            } else {
                emptyList()
            }
            var currentRaw = snapshot.rawItems
            var currentPageNum = snapshot.currentPage
            var nextPageNumber = snapshot.nextPage ?: (snapshot.currentPage + 1)
            var nextCursor = snapshot.nextCursor
            var hasMore = snapshot.hasMore
            var extraSkips = 0
            var initialVisibleCount = -1

            try {
                while (true) {
                    val request = buildFeedRequest(
                        plugin = plugin,
                        siteId = key.siteId,
                        filter = key.filter,
                        page = nextPageNumber,
                        cursor = nextCursor,
                        effectiveBlockedTerms = effectiveBlockedTerms,
                        blockedTermsEnabled = blockedEnabled,
                    )
                    val page = withContext(dispatchers.io) { feedSource.loadFeed(request) }
                    val merged = mergeUniqueMediaItems(currentRaw, page.items)
                    val progressed = merged.size > currentRaw.size ||
                        (page.nextCursor != null && page.nextCursor != nextCursor)
                    val nextHasMore = page.hasMore && progressed
                    val cachedTags = loadCachedTags(key.siteId, merged)
                    if (initialVisibleCount < 0) {
                        initialVisibleCount = countVisible(currentRaw, key.filter, effectiveBlockedTerms, blockedEnabled, cachedTags)
                    }
                    val visibleAfter = countVisible(merged, key.filter, effectiveBlockedTerms, blockedEnabled, cachedTags)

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

                    loadState.update { state ->
                        if (state.loadedKey != key) return@update state
                        state.copy(
                            isLoadingMore = false,
                            paginationErrorMessage = null,
                            rawItems = currentRaw,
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
                loadState.update { state ->
                    if (state.loadedKey != key) return@update state
                    state.copy(
                        isLoadingMore = false,
                        rawItems = currentRaw,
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

    /** Kept for signature compatibility; Explore does not restore scroll anchors so disk writes are skipped. */
    @Suppress("UNUSED_PARAMETER")
    fun saveBrowsePosition(workId: String, throughPage: Int = uiState.value.currentPage) = Unit

    private fun triggerLoad(key: ExploreLoadKey, isRefresh: Boolean) {
        loadJob?.cancel()
        paginateJob?.cancel()
        loadJob = viewModelScope.launch {
            val plugin = siteRegistry.get(key.siteId)
            val feedSource = plugin?.feedSource
            if (plugin == null || feedSource == null) {
                loadState.value = ExploreLoadState(
                    loadedKey = key,
                    isLoading = false,
                    errorMessage = "当前站点不支持发现浏览",
                )
                return@launch
            }

            loadState.update { current ->
                if (isRefresh && current.loadedKey == key) {
                    current.copy(
                        isRefreshing = true,
                        isLoading = false,
                        errorMessage = null,
                        paginationErrorMessage = null,
                        isLoadingMore = false,
                    )
                } else {
                    ExploreLoadState(loadedKey = key, isLoading = true)
                }
            }

            try {
                if (plugin.authProvider.requiresAuthGate) {
                    val auth = withContext(dispatchers.io) { plugin.authProvider.currentAuthState() }
                    if (!auth.isAuthenticated) {
                        loadState.value = ExploreLoadState(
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
                            blockedTermsRepository.observeEffectiveTermsBySite(key.siteId).first()
                        }.getOrDefault(emptyList())
                    }
                } else {
                    emptyList()
                }
                var currentRaw = emptyList<MediaItem>()
                var currentPageNum = 1
                var nextPageNum: Int? = 1
                var nextCursor: String? = null
                var hasMore = false
                var pageTitle: String? = null
                var autoSkipped = 0

                while (true) {
                    val pageToLoad = nextPageNum ?: (currentPageNum + 1)
                    val request = buildFeedRequest(
                        plugin = plugin,
                        siteId = key.siteId,
                        filter = key.filter,
                        page = pageToLoad,
                        cursor = nextCursor,
                        effectiveBlockedTerms = effectiveBlockedTerms,
                        blockedTermsEnabled = blockedEnabled,
                    )
                    val page = withContext(dispatchers.io) { feedSource.loadFeed(request) }
                    val merged = mergeUniqueMediaItems(currentRaw, page.items)
                    val progressed = currentRaw.isEmpty() ||
                        merged.size > currentRaw.size ||
                        (page.nextCursor != null && page.nextCursor != nextCursor)
                    currentRaw = merged
                    currentPageNum = pageToLoad
                    nextPageNum = page.nextPage
                    nextCursor = page.nextCursor
                    hasMore = page.hasMore && progressed
                    if (pageTitle == null) pageTitle = page.title

                    val cachedTags = loadCachedTags(key.siteId, currentRaw)
                    val visibleCount = countVisible(currentRaw, key.filter, effectiveBlockedTerms, blockedEnabled, cachedTags)
                    if (currentRaw.isNotEmpty() && visibleCount == 0 && hasMore && autoSkipped < MAX_AUTO_SKIP_FILTERED_PAGES) {
                        autoSkipped++
                        continue
                    }
                    break
                }

                loadState.value = ExploreLoadState(
                    loadedKey = key,
                    isLoading = false,
                    isRefreshing = false,
                    authGateRequired = false,
                    rawItems = currentRaw,
                    currentPage = currentPageNum,
                    nextPage = nextPageNum,
                    nextCursor = nextCursor,
                    hasMore = hasMore,
                    pageTitle = pageTitle,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                val isAuth = error.isAuthError()
                loadState.update { current ->
                    if (isRefresh && current.loadedKey == key && !isAuth) {
                        current.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = error.toBrowseErrorMessage(),
                        )
                    } else {
                        ExploreLoadState(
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

    private fun countVisible(
        items: List<MediaItem>,
        filter: ExploreFilterState,
        blockedTerms: Collection<String>,
        blockedEnabled: Boolean,
        cachedTags: Map<String, List<TagRef>>,
    ): Int {
        val adv = filter.advancedFilters
        return items.count { item ->
            ContentFilter.isAllowed(
                item = item,
                blockedTerms = blockedTerms,
                tagDictionary = tagDictionary,
                extraTags = cachedTags[item.compositeKey].orEmpty(),
                enabled = blockedEnabled,
            ) && MediaDateParser.matchesDateRange(
                dateLabel = item.dateLabel,
                publishedFrom = adv.publishedFrom,
                publishedTo = adv.publishedTo,
            )
        }
    }

    private fun supportedSortsFor(
        plugin: SitePlugin?,
        siteId: SiteId,
        filter: ExploreFilterState,
    ): List<FeedSort> {
        val request = buildFeedRequest(
            plugin = plugin,
            siteId = siteId,
            filter = filter,
            page = 1,
            cursor = null,
            effectiveBlockedTerms = emptyList(),
        )
        return plugin?.feedSource?.supportedSorts(request)
            ?.takeIf { it.isNotEmpty() }
            ?: plugin?.descriptor?.feedSorts?.takeIf { it.isNotEmpty() }
            ?: listOf(FeedSort.NEWEST)
    }

    private fun normalizeFilterForPlugin(
        plugin: SitePlugin?,
        stored: ExploreFilterState,
        siteLanguage: ComicLanguage,
    ): ExploreFilterState {
        val descriptor = plugin?.descriptor ?: return stored
        val supportsLang = descriptor.hasCapability(SiteCapability.LANGUAGE_FILTER)
        val effectiveLanguage = when {
            !supportsLang -> ComicLanguage.ALL
            stored.language != ComicLanguage.ALL -> stored.language
            else -> siteLanguage
        }
        val validSectionIds = descriptor.sections.filterNot { it.isDirectory }.mapTo(HashSet()) { it.id }
        val validCategories = descriptor.sections.mapNotNull { it.category.takeIf(String::isNotBlank) }.toSet()
        val storedSection = stored.section
        val storedCategory = stored.category
        val safeSection = if (storedSection != null && (validSectionIds.isEmpty() || storedSection in validSectionIds)) {
            storedSection
        } else {
            null
        }
        val safeCategory = if (storedCategory != null && (validCategories.isEmpty() || storedCategory in validCategories)) {
            storedCategory
        } else {
            null
        }
        val provisional = stored.copy(
            section = safeSection,
            category = safeCategory,
            language = effectiveLanguage,
        )
        val supportedSorts = supportedSortsFor(plugin, descriptor.id, provisional)
        val safeSort = if (provisional.sort == FeedSort.DEFAULT || provisional.sort in supportedSorts) {
            provisional.sort
        } else {
            FeedSort.DEFAULT
        }
        return provisional.copy(sort = safeSort)
    }

    private fun buildFeedRequest(
        plugin: SitePlugin?,
        siteId: SiteId,
        filter: ExploreFilterState,
        page: Int,
        cursor: String?,
        effectiveBlockedTerms: Collection<String>,
        blockedTermsEnabled: Boolean = true,
    ): FeedRequest {
        val descriptor = plugin?.descriptor
        val sections = descriptor?.sections?.filterNot { it.isDirectory }.orEmpty()
        val matchedSpec = sections.firstOrNull { spec ->
            (!filter.section.isNullOrBlank() && spec.id == filter.section) ||
                (!filter.category.isNullOrBlank() && spec.category == filter.category)
        }
        val effectiveSection = filter.section
            ?: sections.firstOrNull()?.id
            ?: "latest"
        val effectiveSort = if (filter.sort != FeedSort.DEFAULT) {
            filter.sort
        } else {
            matchedSpec?.defaultSort ?: descriptor?.feedSorts?.firstOrNull() ?: FeedSort.NEWEST
        }
        val effectiveLanguage = if (descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true) {
            filter.language
        } else {
            ComicLanguage.ALL
        }
        return FeedRequest(
            siteId = siteId,
            section = effectiveSection,
            category = filter.category,
            sort = effectiveSort,
            language = effectiveLanguage,
            page = page,
            cursor = cursor,
            mediaKind = matchedSpec?.mediaKind,
            advancedFilters = if (blockedTermsEnabled) {
                BlockedTermExcludeInjection.apply(
                    filter.advancedFilters,
                    effectiveBlockedTerms,
                    tagDictionary,
                )
            } else {
                filter.advancedFilters
            },
        )
    }

    private fun buildDirectorySections(plugin: SitePlugin?): List<SiteSectionSpec> {
        if (plugin == null) return emptyList()
        val fromSource = plugin.directorySource?.directorySections().orEmpty()
        if (fromSource.isNotEmpty()) return fromSource
        return plugin.descriptor.sections.filter { it.isDirectory }
    }

    private fun resolveActiveSiteId(
        preferred: SiteId,
        policy: PrivateLibraryVisibility? = privateLibrary?.snapshot(includeUnlocked = true),
    ): SiteId {
        return visibleDescriptors(policy).activeBrowseSite(preferred)
    }
}
