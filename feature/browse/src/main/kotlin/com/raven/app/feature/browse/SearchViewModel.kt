package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.BlockedTermExcludeInjection
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.BlockedTermsRepository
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
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(
    initialRoute: RavenRoute.Search = RavenRoute.Search(),
    private val siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    private val searchHistoryRepository: SearchHistoryRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val blockedTermsRepository: BlockedTermsRepository,
    private val historyRepository: HistoryRepository,
    private val shelfRepository: ShelfRepository,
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
    private fun visibleSearchableDescriptors(policy: PrivateLibraryVisibility? = privateLibrary?.snapshot(includeUnlocked = true)): List<SiteDescriptor> =
        if (policy == null && privateLibrary != null) emptyList()
        else searchableDescriptors.filter { policy?.allowsSite(it.id) != false }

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

    // Cross-site results span many sites, so aggregate download state across all of them.
    val downloadStates: StateFlow<Map<String, MediaCardDownloadState>> = (
        mediaActions?.downloadStatesFlow(null) ?: flowOf(emptyMap())
        ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyMap(),
    )

    val actionMessage: StateFlow<String?> = mediaActions?.messages
        ?: MutableStateFlow<String?>(null).asStateFlow()

    private val searchablePlugins: List<SitePlugin> = siteRegistry.allPlugins().filter { it.searchSource != null }
    private val searchableDescriptors: List<SiteDescriptor> = searchablePlugins.map { it.descriptor }
    private val searchableIdSet: Set<SiteId> = searchableDescriptors.mapTo(HashSet()) { it.id }

    private val crossSitesMutex = Mutex()
    private val initialCrossSiteIds = MutableStateFlow(
        MediaKind.entries.firstOrNull { it.name == initialRoute.initialMediaKind }
            ?.let { kind -> searchableDescriptors.filter { kind in it.supportedKinds }.map { it.id } }
            ?.takeIf { it.isNotEmpty() },
    )

    /**
     * Site supplied by the originating screen (e.g. gallery detail opened from a library shelf).
     * Single-site search and history must use it instead of the ambient active site, otherwise
     * a search started from site B's work runs against site A.
     */
    private val sourceSiteId: SiteId? = initialRoute.sourceSiteId
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { SiteId.of(it) }.getOrNull() }

    /** Set when the user explicitly picks a site in Search, which must win over [sourceSiteId]. */
    private val manualSiteOverride = MutableStateFlow<SiteId?>(null)

    private fun resolveSearchSiteId(
        settings: AppSettings,
        selectedSiteId: SiteId? = manualSiteOverride.value,
        policy: PrivateLibraryVisibility? = privateLibrary?.snapshot(includeUnlocked = true),
    ): SiteId {
        val preferred = selectedSiteId ?: sourceSiteId ?: settings.activeSiteId
        return visibleDescriptors(policy).activeBrowseSite(preferred)
    }

    private val inputState = MutableStateFlow(
        SearchInputState(
            mode = if (initialRoute.crossSite) SearchMode.CROSS_SITE else SearchMode.SINGLE_SITE,
            query = initialRoute.initialQuery?.trim().orEmpty(),
        ),
    )

    private val singleSiteRunner = SingleSiteSearchRunner(
        scope = viewModelScope,
        dispatchers = dispatchers,
        siteRegistry = siteRegistry,
        preferences = preferencesRepository,
        blockedTerms = blockedTermsRepository,
        tagDictionary = tagDictionary,
        inputState = { inputState.value },
        currentGeneration = { searchGeneration },
        mediaTagCache = mediaTagCacheRepository,
    )

    private val crossSiteRunner = CrossSiteSearchRunner(
        scope = viewModelScope,
        dispatchers = dispatchers,
        siteRegistry = siteRegistry,
        preferences = preferencesRepository,
        blockedTerms = blockedTermsRepository,
        tagDictionary = tagDictionary,
        inputState = { inputState.value },
        currentGeneration = { searchGeneration },
    )

    /**
     * Monotonic intent generation. Bumped on every submit/clear so a stale prepare phase (settings
     * fetch, history write) that finishes late cannot start a request or cancel a newer one.
     */
    private var searchGeneration: Long = 0L
    private val shelfController = BrowseShelfController(
        shelfRepository = shelfRepository,
        scope = viewModelScope,
        ioDispatcher = dispatchers.io,
    )

    val shelfPickerShelves: StateFlow<List<ShelfWithSummary>> get() = shelfController.shelves
    val inspectedShelfIds: StateFlow<Set<String>> get() = shelfController.inspectedShelfIds

    private val activeSiteIdFlow = combine(
        preferencesRepository.settings,
        manualSiteOverride,
        visibilityFlow,
        ::resolveSearchSiteId,
    ).distinctUntilChanged()

    private val activeEffectiveBlockedFlow = activeSiteIdFlow.flatMapLatest { siteId ->
        blockedTermsRepository.observeEffectiveTermsBySite(siteId)
    }

    private val discoveryBlockedFlow = combine(
        preferencesRepository.settings.map { it.blockedTermsEnabled }.distinctUntilChanged(),
        activeEffectiveBlockedFlow,
    ) { enabled, terms -> if (enabled) terms else emptyList() }.distinctUntilChanged()

    private val discoveryController = SearchDiscoveryController(
        dispatchers = dispatchers,
        siteRegistry = siteRegistry,
        activeSiteIdFlow = activeSiteIdFlow,
        visibilityFlow = visibilityFlow,
        effectiveBlockedFlow = discoveryBlockedFlow,
        tagDictionary = tagDictionary,
    )

    internal fun cachedDiscoverySiteIdsForTest(): Set<SiteId> = discoveryController.cachedSiteIdsForTest()

    private val cachedTagsFlow = mediaTagCacheRepository?.observeAllTags() ?: flowOf(emptyMap())
    private val dictRevisionFlow = tagDictionaryRepository?.observeRevision() ?: flowOf(0L)

    private val discoveryFlow = discoveryController.flow

    private val mergedHistoryFlow = searchHistoryRepository
        .observeAll(limit = MAX_HISTORY_CHIPS)
        .map { entries -> mergeSearchHistoryEntries(entries, limit = MAX_HISTORY_CHIPS) }

    private val sharedWatchProgressMapFlow = historyRepository
        .observeAllWatchProgress()
        .map { watches -> watches.associate { it.compositeKey to it.progressFraction } }

    private val sharedReadingProgressMapFlow = historyRepository
        .observeAllReadingProgress()
        .map { readings -> readings.associate { it.compositeKey to it.progressFraction } }

    private val sharedTopDbFlow = combine(
        mergedHistoryFlow,
        subscriptionRepository.observeSavedSearches(),
        blockedTermsRepository.observeAllGrouped(),
    ) { history, saved, groupedBlocked ->
        Triple(history, saved, groupedBlocked)
    }

    private val sharedBottomDbFlow = combine(
        sharedWatchProgressMapFlow,
        sharedReadingProgressMapFlow,
        shelfRepository.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
        cachedTagsFlow,
        dictRevisionFlow,
    ) { watches, readings, watchLater, cachedTags, dictRevision ->
        SearchBottomDbSlice(
            watchProgressMap = watches,
            readingProgressMap = readings,
            watchLaterKeys = watchLater,
            cachedTagsByKey = cachedTags,
            dictRevision = dictRevision,
        )
    }

    private val dbContextFlow = combine(
        sharedTopDbFlow,
        activeEffectiveBlockedFlow,
        sharedBottomDbFlow,
    ) { (history, saved, groupedBlocked), activeEffectiveBlocked, right ->
        SearchDbContext(
            history = history,
            savedSearches = saved,
            blockedTermsBySite = groupedBlocked,
            activeSiteEffectiveBlocked = activeEffectiveBlocked,
            cachedTagsByKey = right.cachedTagsByKey,
            watchProgressMap = right.watchProgressMap,
            readingProgressMap = right.readingProgressMap,
            watchLaterKeys = right.watchLaterKeys,
            dictRevision = right.dictRevision,
        )
    }

    val uiState: StateFlow<SearchUiState> = combine(
        combine(preferencesRepository.settings, initialCrossSiteIds, visibilityFlow) { settings, routeSites, policy ->
            val effective = if (routeSites == null) settings else settings.copy(crossSearchSiteIds = routeSites)
            effective to policy
        },
        combine(inputState, discoveryFlow) { input, discovery -> input to discovery },
        singleSiteRunner.state,
        crossSiteRunner.state,
        dbContextFlow,
    ) { (settings, policy), inputAndDiscovery, single, cross, db ->
        val (input, discovery) = inputAndDiscovery
        val currentDescriptors = visibleDescriptors(policy)
        if (allDescriptors.isNotEmpty() && currentDescriptors.isEmpty()) {
            return@combine SearchUiState(mode = input.mode)
        }
        val currentSearchable = visibleSearchableDescriptors(policy)
        val currentSearchableIds = currentSearchable.mapTo(HashSet()) { it.id }
        // A search launched from a gallery's site targets that site, not the ambient active one.
        val activeSiteId = resolveSearchSiteId(settings, policy = policy)
        buildSearchUiState(
            settings = settings,
            input = input,
            discovery = discovery,
            single = single,
            cross = cross,
            db = db,
            activeSiteId = activeSiteId,
            activePlugin = siteRegistry.get(activeSiteId),
            allDescriptors = currentDescriptors,
            searchableDescriptors = currentSearchable,
            searchableIdSet = currentSearchableIds,
            tagDictionary = tagDictionary,
        )
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L, replayExpirationMillis = 0),
        initialValue = if (privateLibrary == null) {
            SearchUiState(
                mode = if (initialRoute.crossSite) SearchMode.CROSS_SITE else SearchMode.SINGLE_SITE,
                activeSite = allDescriptors.firstOrNull(),
                allSites = allDescriptors,
                searchableSites = searchableDescriptors,
                query = initialRoute.initialQuery?.trim().orEmpty(),
                selectedCrossSiteIds = initialCrossSiteIds.value ?: searchableDescriptors.map { it.id },
            )
        } else {
            SearchUiState(mode = if (initialRoute.crossSite) SearchMode.CROSS_SITE else SearchMode.SINGLE_SITE)
        },
    )

    init {
        val startQuery = initialRoute.initialQuery?.trim().orEmpty()
        if (startQuery.isNotEmpty()) {
            viewModelScope.launch {
                submitSearch()
            }
        }
    }

    fun getPlugin(siteId: SiteId): SitePlugin? = siteRegistry.get(siteId)

    fun setMode(mode: SearchMode) {
        if (inputState.value.mode == mode) return
        searchGeneration++
        singleSiteRunner.cancel()
        crossSiteRunner.cancelAll()
        val snapshot = inputState.value
        val q = snapshot.query.trim()
        val staleSubmitted = q.isEmpty() || q != snapshot.submittedQuery
        if (mode == SearchMode.CROSS_SITE && staleSubmitted) {
            crossSiteRunner.reset()
        } else if (mode == SearchMode.SINGLE_SITE && (staleSubmitted || (q.isEmpty() && snapshot.advancedFilters.isEmpty))) {
            singleSiteRunner.reset(uiState.value.activeSite?.id)
        }
        inputState.update {
            it.copy(
                mode = mode,
                submittedQuery = if (q.isEmpty()) "" else it.submittedQuery,
                crossSiteFilterSiteId = null,
            )
        }
        if (q.isNotEmpty() || (mode == SearchMode.SINGLE_SITE && !snapshot.advancedFilters.isEmpty)) {
            submitSearch()
        }
    }

    fun selectActiveSite(siteId: SiteId) {
        if (visibleDescriptors().none { it.id == siteId }) return
        // An explicit pick overrides any gallery-derived source site for this search session.
        manualSiteOverride.value = siteId
        singleSiteRunner.reset(siteId)
        inputState.update {
            it.copy(
                scope = SearchScope.ALL,
                sort = FeedSort.DEFAULT,
                languageOverride = null,
                advancedFilters = AdvancedSearchFilters(),
            )
        }
        viewModelScope.launch {
            preferencesRepository.selectActiveSiteAndRecordOpen(siteId)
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

    fun updateQuery(newQuery: String) {
        inputState.update { it.copy(query = newQuery, lastSavedNotice = null) }
    }

    fun clearQuery() {
        // Bump generation first so any in-flight prepare phase is invalidated before we reset state.
        searchGeneration++
        singleSiteRunner.cancel()
        crossSiteRunner.cancelAll()
        inputState.update { it.copy(query = "", submittedQuery = "", crossSiteFilterSiteId = null) }
        singleSiteRunner.reset(uiState.value.activeSite?.id)
        crossSiteRunner.reset()
    }

    fun applyTagSuggestion(suggestion: TagSuggestion, autoSubmit: Boolean = false) {
        val nextQuery = applySuggestionToken(inputState.value.query, suggestion.slug)
        inputState.update { it.copy(query = nextQuery) }
        if (autoSubmit) {
            submitSearch()
        }
    }

    fun selectScope(scope: SearchScope) {
        if (inputState.value.scope == scope) return
        inputState.update { it.copy(scope = scope) }
        if (inputState.value.mode == SearchMode.SINGLE_SITE &&
            (inputState.value.query.isNotBlank() || !inputState.value.advancedFilters.isEmpty)
        ) {
            submitSearch()
        }
    }

    fun selectSort(sort: FeedSort) {
        val current = inputState.value
        if (current.sort == sort) return
        inputState.update { it.copy(sort = sort) }

        val hasQuery = current.query.isNotBlank()
        val hasFilters = !current.advancedFilters.isEmpty
        when (current.mode) {
            SearchMode.SINGLE_SITE -> {
                if (!hasQuery && !hasFilters) return
                val singleSnap = singleSiteRunner.current()
                val plugin = singleSnap.siteId?.let { siteRegistry.get(it) }
                if (singleSnap.hasSearched && plugin != null) {
                    val nativeSorts = resolveNativeSearchSorts(plugin, current.scope)
                    val targetServerSort = resolveCompatibleServerSort(nativeSorts, sort)
                    if (singleSnap.fetchedSort == targetServerSort) {
                        return
                    }
                }
                submitSearch()
            }
            SearchMode.CROSS_SITE -> {
                if (!hasQuery) return
                if (crossSiteRunner.state.value.hasSearched) {
                    submitSearch()
                }
            }
        }
    }

    fun applyAdvancedFilters(
        filters: AdvancedSearchFilters,
        language: ComicLanguage,
        autoSubmit: Boolean = true,
    ) {
        inputState.update {
            it.copy(
                advancedFilters = filters,
                languageOverride = language,
            )
        }
        if (autoSubmit && inputState.value.mode == SearchMode.SINGLE_SITE) {
            submitSearch()
        }
    }

    fun clearAdvancedFilters(autoSubmit: Boolean = false) {
        inputState.update {
            it.copy(
                advancedFilters = AdvancedSearchFilters(),
                languageOverride = ComicLanguage.ALL,
            )
        }
        if (autoSubmit && inputState.value.query.isNotBlank()) {
            submitSearch()
        }
    }

    fun setDateRange(publishedFrom: String?, publishedTo: String?) {
        val cleanFrom = publishedFrom?.trim()?.takeIf { it.isNotEmpty() }
        val cleanTo = publishedTo?.trim()?.takeIf { it.isNotEmpty() }
        inputState.update { current ->
            current.copy(
                advancedFilters = current.advancedFilters.copy(
                    publishedFrom = cleanFrom,
                    publishedTo = cleanTo,
                ),
            )
        }
    }

    fun toggleCrossSearchSite(siteId: SiteId) {
        if (siteId !in searchableIdSet) return
        viewModelScope.launch {
            crossSitesMutex.withLock {
                val settings = preferencesRepository.currentSettings()
                val allowed = visibleSearchableDescriptors()
                val allowedIds = allowed.mapTo(HashSet()) { it.id }
                if (siteId !in allowedIds) return@withLock
                val currentSelection = (initialCrossSiteIds.value ?: settings.crossSearchSiteIds)
                    .filter { it in allowedIds }
                    .ifEmpty { allowed.map { it.id } }
                val next = if (siteId in currentSelection) {
                    if (currentSelection.size <= 1) currentSelection else currentSelection - siteId
                } else {
                    currentSelection + siteId
                }
                val persisted = if (next.size == allowed.size) emptyList() else next
                preferencesRepository.setCrossSearchSiteIds(persisted)
                initialCrossSiteIds.value = null
            }
        }
    }

    fun selectAllCrossSearchSites() {
        viewModelScope.launch {
            crossSitesMutex.withLock {
                preferencesRepository.setCrossSearchSiteIds(emptyList())
                initialCrossSiteIds.value = null
            }
        }
    }

    /**
     * 按大分类整体切换跨站搜索来源：
     * - 该分类已全部选中 → 从当前选择中移除（至少保留 1 个站点）；
     * - 否则 → 把该分类全部站点并入当前选择。
     * 选择集合等于全部可搜索站点时持久化为空列表（空列表语义即「全部」）。
     */
    fun toggleCrossSearchSitesByKind(kind: MediaKind) {
        viewModelScope.launch {
            crossSitesMutex.withLock {
                val allowed = visibleSearchableDescriptors()
                val allowedIds = allowed.mapTo(HashSet()) { it.id }
                val kindIds = allowed.filter { it.primaryKind == kind }.map { it.id }
                if (kindIds.isEmpty()) return@withLock
                val settings = preferencesRepository.currentSettings()
                val current = (initialCrossSiteIds.value ?: settings.crossSearchSiteIds)
                    .filter { it in allowedIds }
                    .ifEmpty { allowed.map { it.id } }
                val kindSet = kindIds.toSet()
                val next = if (current.toSet().containsAll(kindSet)) {
                    val remaining = current.filterNot { it in kindSet }
                    if (remaining.isEmpty()) current else remaining
                } else {
                    (current + kindIds).distinct()
                }
                preferencesRepository.setCrossSearchSiteIds(
                    normalizeCrossSiteSelection(next, allowed, allowedIds),
                )
                initialCrossSiteIds.value = null
            }
        }
    }

    /** 一次性应用来源选择（来源面板「应用」按钮）。空集合视为无效，保持原选择。 */
    fun applyCrossSearchSites(siteIds: Collection<SiteId>) {
        viewModelScope.launch {
            crossSitesMutex.withLock {
                val allowed = visibleSearchableDescriptors()
                val allowedIds = allowed.mapTo(HashSet()) { it.id }
                val cleaned = siteIds.distinct().filter { it in allowedIds }
                if (cleaned.isEmpty()) return@withLock
                preferencesRepository.setCrossSearchSiteIds(
                    normalizeCrossSiteSelection(cleaned, allowed, allowedIds),
                )
                initialCrossSiteIds.value = null
            }
        }
    }

    private fun normalizeCrossSiteSelection(ids: List<SiteId>): List<SiteId> {
        val allowed = visibleSearchableDescriptors()
        val allowedIds = allowed.mapTo(HashSet()) { it.id }
        return normalizeCrossSiteSelection(ids.filter { it in allowedIds }, allowed, allowedIds)
    }

    fun toggleCrossSiteResultFilter(siteId: SiteId) {
        inputState.update { current ->
            val next = if (current.crossSiteFilterSiteId == siteId) null else siteId
            current.copy(crossSiteFilterSiteId = next)
        }
    }

    fun selectHistoryEntry(entry: SearchHistoryEntry) {
        val targetMode = if (entry.siteId == SiteId.GLOBAL) {
            SearchMode.CROSS_SITE
        } else {
            SearchMode.SINGLE_SITE
        }
        searchGeneration++
        singleSiteRunner.cancel()
        crossSiteRunner.cancelAll()
        if (targetMode == SearchMode.CROSS_SITE) {
            crossSiteRunner.reset()
        } else {
            singleSiteRunner.reset(entry.siteId)
        }
        inputState.update {
            it.copy(
                mode = targetMode,
                query = entry.query,
                scope = entry.scope,
                sort = FeedSort.DEFAULT,
                languageOverride = null,
                advancedFilters = AdvancedSearchFilters(),
                crossSiteFilterSiteId = null,
            )
        }
        if (targetMode == SearchMode.CROSS_SITE) {
            submitSearch(overrideMode = SearchMode.CROSS_SITE)
        } else {
            val siteId = entry.siteId
            if (siteRegistry.get(siteId) == null) {
                submitSearch(overrideMode = SearchMode.SINGLE_SITE)
            } else {
                manualSiteOverride.value = siteId
                viewModelScope.launch {
                    preferencesRepository.selectActiveSiteAndRecordOpen(siteId)
                    submitSearch(overrideMode = SearchMode.SINGLE_SITE, overrideSingleSiteId = siteId)
                }
            }
        }
    }

    fun removeHistoryEntry(entry: SearchHistoryEntry) {
        viewModelScope.launch {
            searchHistoryRepository.removeByQueryAndScope(entry.query, entry.scope)
        }
    }

    fun clearSiteHistory() {
        viewModelScope.launch {
            searchHistoryRepository.clearAll()
        }
    }

    fun saveCurrentSearch(rawName: String) {
        val input = inputState.value
        viewModelScope.launch {
            val settings = preferencesRepository.currentSettings()
            val activeSiteId = resolveSearchSiteId(settings)
            val activeSite = siteRegistry.get(activeSiteId)?.descriptor
            val allowed = visibleSearchableDescriptors()
            val allowedIds = allowed.mapTo(HashSet()) { it.id }
            val selectedCross = (initialCrossSiteIds.value ?: settings.crossSearchSiteIds)
                .filter { it in allowedIds }
                .ifEmpty { allowed.map { it.id } }
            val targetSiteIds = when (input.mode) {
                SearchMode.SINGLE_SITE -> listOfNotNull(activeSite?.id)
                SearchMode.CROSS_SITE -> selectedCross
            }
            if (targetSiteIds.isEmpty()) return@launch
            val fallbackName = input.query.trim().ifBlank {
                activeSite?.shortName?.let { "$it 筛选搜索" } ?: "已保存搜索"
            }
            val cleanName = rawName.trim()
                .ifBlank { fallbackName }
                .take(SubscriptionRepository.MAX_SAVED_SEARCH_NAME_LENGTH)
            val effectiveSort = when {
                input.sort != FeedSort.DEFAULT -> input.sort
                input.mode == SearchMode.CROSS_SITE -> FeedSort.RELEVANCE
                else -> resolveNativeSearchSorts(siteRegistry.get(activeSiteId), input.scope).first()
            }
            val effectiveLanguage = input.languageOverride ?: settings.languageFor(activeSiteId)

            val saved = subscriptionRepository.saveSavedSearch(
                SavedSearch(
                    id = "",
                    name = cleanName,
                    query = input.query.trim(),
                    scope = input.scope,
                    siteIds = targetSiteIds,
                    sort = effectiveSort,
                    language = effectiveLanguage,
                    filters = input.advancedFilters,
                ),
            )
            inputState.update { it.copy(lastSavedNotice = "已保存搜索「${saved.name}」") }
        }
    }

    fun dismissSavedSearchNotice() {
        inputState.update { it.copy(lastSavedNotice = null) }
    }

    fun completeSearchTutorial() {
        viewModelScope.launch(dispatchers.io) {
            preferencesRepository.markTutorialSeen(com.raven.app.core.model.FeatureTutorialIds.SEARCH_DISCOVER)
        }
    }

    fun skipAllTutorials() {
        viewModelScope.launch(dispatchers.io) {
            preferencesRepository.markTutorialsSeen(com.raven.app.core.model.FeatureTutorialIds.ALL)
        }
    }

    fun applySavedSearch(savedSearch: SavedSearch) {
        val allowedIds = visibleSearchableDescriptors().mapTo(HashSet()) { it.id }
        val validSites = savedSearch.siteIds.filter { it in allowedIds }
        val targetMode = if (validSites.size > 1) SearchMode.CROSS_SITE else SearchMode.SINGLE_SITE

        searchGeneration++
        singleSiteRunner.cancel()
        crossSiteRunner.cancelAll()
        if (targetMode == SearchMode.CROSS_SITE) {
            crossSiteRunner.reset()
        } else {
            singleSiteRunner.reset(validSites.firstOrNull())
        }
        viewModelScope.launch {
            if (targetMode == SearchMode.SINGLE_SITE && validSites.size == 1) {
                manualSiteOverride.value = validSites.first()
                preferencesRepository.setActiveSiteId(validSites.first())
            } else if (targetMode == SearchMode.CROSS_SITE) {
                crossSitesMutex.withLock {
                    preferencesRepository.setCrossSearchSiteIds(normalizeCrossSiteSelection(validSites))
                }
            }
            inputState.update {
                it.copy(
                    mode = targetMode,
                    query = savedSearch.query,
                    scope = savedSearch.scope,
                    sort = savedSearch.sort,
                    languageOverride = savedSearch.language.takeUnless {
                        it == ComicLanguage.ALL && savedSearch.filters.siteLanguages.isNotEmpty()
                    },
                    advancedFilters = savedSearch.filters,
                    crossSiteFilterSiteId = null,
                )
            }
            submitSearch(
                overrideMode = targetMode,
                overrideSingleSiteId = validSites.firstOrNull(),
                overrideCrossSiteIds = validSites.takeIf { targetMode == SearchMode.CROSS_SITE },
            )
        }
    }

    fun deleteSavedSearch(id: String) {
        viewModelScope.launch {
            subscriptionRepository.deleteSavedSearch(id)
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

    fun submitSearch(
        overrideMode: SearchMode? = null,
        overrideSingleSiteId: SiteId? = null,
        overrideCrossSiteIds: List<SiteId>? = null,
    ) {
        val currentInput = inputState.value
        val mode = overrideMode ?: currentInput.mode
        val trimmedQuery = currentInput.query.trim()
        val hasFilters = !currentInput.advancedFilters.isEmpty

        if (mode == SearchMode.CROSS_SITE && trimmedQuery.isEmpty()) return
        if (mode == SearchMode.SINGLE_SITE && trimmedQuery.isEmpty() && !hasFilters) return

        inputState.update { it.copy(submittedQuery = trimmedQuery, crossSiteFilterSiteId = null) }

        val generation = ++searchGeneration
        viewModelScope.launch {
            val settings = preferencesRepository.currentSettings()
            // A newer submit or a clear happened while we were reading settings: abandon silently.
            if (generation != searchGeneration) return@launch
            val policy = privateLibrary?.current()
            val activeSiteId = overrideSingleSiteId ?: resolveSearchSiteId(settings, policy = policy)
            val allowed = visibleSearchableDescriptors(policy)
            if (mode == SearchMode.SINGLE_SITE && visibleDescriptors(policy).none { it.id == activeSiteId }) return@launch
            if (mode == SearchMode.CROSS_SITE && allowed.isEmpty()) return@launch
            val allowedIds = allowed.mapTo(HashSet()) { it.id }
            val selectedCross = (overrideCrossSiteIds ?: initialCrossSiteIds.value ?: settings.crossSearchSiteIds)
                .filter { it in allowedIds }
                .ifEmpty { allowed.map { it.id } }

            val historySiteId = if (mode == SearchMode.CROSS_SITE) SiteId.GLOBAL else activeSiteId
            val isIncognito = if (mode == SearchMode.CROSS_SITE) {
                settings.incognitoMode
            } else {
                settings.isIncognitoForSite(activeSiteId)
            }
            if (trimmedQuery.isNotEmpty() && !isIncognito) {
                searchHistoryRepository.recordSearch(historySiteId, trimmedQuery, currentInput.scope)
            }
            // Re-check after the suspending history write, then hand the generation to the worker so
            // it cannot be mistaken for the latest intent once it actually starts the request.
            if (generation != searchGeneration) return@launch

            when (mode) {
                SearchMode.SINGLE_SITE -> singleSiteRunner.start(
                    targetSiteId = activeSiteId,
                    query = trimmedQuery,
                    inputSnapshot = currentInput,
                    siteLanguage = settings.languageFor(activeSiteId),
                    generation = generation,
                )
                SearchMode.CROSS_SITE -> crossSiteRunner.start(
                    targetSiteIds = selectedCross,
                    query = trimmedQuery,
                    requestedSort = currentInput.sort.takeUnless { it == FeedSort.DEFAULT } ?: FeedSort.RELEVANCE,
                    generation = generation,
                )
            }
        }
    }

    fun loadNextSingleSitePage() {
        if (visibleDescriptors().any { it.id == singleSiteRunner.current().siteId }) singleSiteRunner.loadNextPage()
    }

    fun retryCrossSite(siteId: SiteId) {
        if (visibleSearchableDescriptors().any { it.id == siteId }) crossSiteRunner.retry(siteId)
    }

    fun loadMoreCrossSite(siteId: SiteId) {
        if (visibleSearchableDescriptors().any { it.id == siteId }) crossSiteRunner.loadMore(siteId)
    }

    companion object {
        const val MAX_CONCURRENT_CROSS_SITE_SEARCHES: Int = 3
        const val MAX_HISTORY_CHIPS: Int = 30
        const val MAX_SERVER_EXCLUDE_BLOCKED_TERMS: Int = BlockedTermExcludeInjection.MAX_SERVER_EXCLUDE_BLOCKED_TERMS
        const val DISCOVERY_CACHE_TTL_MS: Long = 10L * 60_000L
        const val MAX_TRENDING_TAGS: Int = 12
        const val MAX_HOT_TAG_RANKING: Int = 10
        const val MAX_HOT_WORKS_RANKING: Int = 10

        internal fun mergeBlockedExcludeTags(
            existingExcludeTags: List<String>,
            effectiveBlockedTerms: Collection<String>,
            tagDictionary: TagDictionary,
            maxTerms: Int = MAX_SERVER_EXCLUDE_BLOCKED_TERMS,
        ): List<String> = BlockedTermExcludeInjection.merge(
            existingExcludeTags = existingExcludeTags,
            effectiveBlockedTerms = effectiveBlockedTerms,
            tagDictionary = tagDictionary,
            maxTerms = maxTerms,
        )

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

        private val VIDEO_LOCAL_FALLBACK_SORTS: List<FeedSort> = listOf(
            FeedSort.NEWEST,
            FeedSort.OLDEST,
            FeedSort.VIEWS,
            FeedSort.LIKES,
            FeedSort.RATING,
            FeedSort.DURATION,
        )

        private val GALLERY_LOCAL_FALLBACK_SORTS: List<FeedSort> = listOf(
            FeedSort.NEWEST,
            FeedSort.OLDEST,
            FeedSort.VIEWS,
            FeedSort.LIKES,
            FeedSort.RATING,
        )

        internal fun resolveNativeSearchSorts(
            plugin: SitePlugin?,
            scope: SearchScope,
        ): List<FeedSort> {
            if (plugin == null) return listOf(FeedSort.RELEVANCE)
            val explicit = plugin.searchSource?.supportedSearchSorts(scope).orEmpty()
            if (explicit.isNotEmpty()) return explicit.distinct()
            val fromFeed = plugin.feedSource?.supportedSorts(
                FeedRequest(
                    siteId = plugin.id,
                    query = "q",
                    scope = scope,
                ),
            ).orEmpty()
            if (fromFeed.isNotEmpty()) return fromFeed.distinct()
            val fromDescriptor = plugin.descriptor.feedSorts
            return if (fromDescriptor.isNotEmpty()) {
                buildList {
                    if (scope == SearchScope.ALL) add(FeedSort.RELEVANCE)
                    fromDescriptor.forEach { if (it !in this) add(it) }
                }
            } else {
                listOf(FeedSort.RELEVANCE)
            }
        }

        internal fun buildLocalFallbackSorts(
            primaryKind: MediaKind?,
            nativeSorts: List<FeedSort>,
        ): List<FeedSort> {
            val candidates = if (primaryKind == MediaKind.VIDEO || primaryKind == null) {
                VIDEO_LOCAL_FALLBACK_SORTS
            } else {
                GALLERY_LOCAL_FALLBACK_SORTS
            }
            return candidates.filter { it !in nativeSorts }
        }

        internal fun resolveCompatibleServerSort(
            nativeSorts: List<FeedSort>,
            requested: FeedSort,
        ): FeedSort {
            if (nativeSorts.isEmpty()) return requested.takeUnless { it == FeedSort.DEFAULT } ?: FeedSort.RELEVANCE
            if (requested == FeedSort.DEFAULT) return nativeSorts.first()
            if (requested in nativeSorts) return requested
            val fallbacks: List<FeedSort> = when (requested) {
                FeedSort.OLDEST -> listOf(FeedSort.NEWEST, FeedSort.RELEVANCE)
                FeedSort.LIKES -> listOf(FeedSort.RATING, FeedSort.POPULAR, FeedSort.VIEWS)
                FeedSort.RATING -> listOf(FeedSort.LIKES, FeedSort.POPULAR, FeedSort.VIEWS)
                FeedSort.VIEWS -> listOf(FeedSort.POPULAR, FeedSort.TRENDING, FeedSort.LIKES)
                FeedSort.POPULAR -> listOf(FeedSort.VIEWS, FeedSort.TRENDING, FeedSort.LIKES, FeedSort.RATING)
                FeedSort.TRENDING -> listOf(FeedSort.POPULAR, FeedSort.VIEWS, FeedSort.NEWEST)
                FeedSort.DURATION -> listOf(FeedSort.RELEVANCE, FeedSort.NEWEST)
                FeedSort.NEWEST -> listOf(FeedSort.RELEVANCE)
                FeedSort.RELEVANCE -> listOf(FeedSort.NEWEST)
                FeedSort.RANDOM -> listOf(FeedSort.RELEVANCE, FeedSort.NEWEST)
                FeedSort.DEFAULT -> emptyList()
            }
            return fallbacks.firstOrNull { it in nativeSorts } ?: nativeSorts.first()
        }
    }

    /** 「从链接打开」：公开解析站点链接，绝不附带任何账号凭据；私密空间锁定时隐藏私密站点识别结果。 */
    fun resolveOpenLinkPreview(rawText: String): OpenLinkPreview? {
        val preview = siteRegistry.resolveOpenLinkPreview(rawText) ?: return null
        val policy = privateLibrary?.snapshot(includeUnlocked = true)
        if (privateLibrary != null && policy?.allowsSite(preview.siteId) != true) return null
        return preview
    }
}
