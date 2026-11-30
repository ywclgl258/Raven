package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.BlockedTermExcludeInjection
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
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
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.workId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

private data class SiteFeedNetworkState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val authGateRequired: Boolean = false,
    val errorMessage: String? = null,
    val paginationErrorMessage: String? = null,
    val rawItems: List<MediaItem> = emptyList(),
    val serverTitle: String? = null,
    val currentPage: Int = 1,
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
)

class SiteFeedViewModel(
    val route: RavenRoute.SiteFeed,
    private val siteRegistry: SiteRegistry,
    private val preferencesRepository: PreferencesRepository,
    private val blockedTermsRepository: BlockedTermsRepository,
    private val historyRepository: HistoryRepository,
    private val shelfRepository: ShelfRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val browsePositionRepository: BrowsePositionRepository,
    private val dispatchers: AppDispatchers,
    private val tagDictionary: TagDictionary = TagDictionary.default,
    private val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    private val tagDictionaryRepository: TagDictionaryRepository? = null,
    favoriteRepository: FavoriteRepository? = null,
    downloadStateRepository: DownloadStateRepository? = null,
    downloadEnqueuer: BrowseDownloadEnqueuer? = null,
) : ViewModel() {

    val siteId: SiteId? = runCatching { SiteId.of(route.siteId) }.getOrNull()
    val plugin: SitePlugin? = siteId?.let(siteRegistry::get)
    private val scope: SearchScope = SearchScope.entries.firstOrNull {
        it.name.equals(route.scope, ignoreCase = true)
    } ?: SearchScope.ALL
    private val querySlug: String? = route.query?.trim()?.takeIf { it.isNotEmpty() }
    // Share-link fidelity: honor the route's persisted sort / starting page / media kind / tags.
    private val initialSort: FeedSort = route.sort
        ?.let { name -> FeedSort.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
        ?: FeedSort.DEFAULT
    private val initialPage: Int = (route.page ?: 1).coerceAtLeast(1)
    private val routeMediaKind: MediaKind? = route.mediaKind
        ?.let { name -> MediaKind.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
    private val routeIncludeTags: List<String> = route.includeTags.map { it.trim() }.filter { it.isNotEmpty() }
    private val canSubscribe: Boolean =
        querySlug != null && scope in setOf(SearchScope.TAG, SearchScope.AUTHOR, SearchScope.CHARACTER)

    private val selectedSort = MutableStateFlow(initialSort)
    private val networkState = MutableStateFlow(SiteFeedNetworkState())

    private var loadJob: Job? = null
    private var paginateJob: Job? = null
    private var browsePositionJob: Job? = null
    // Only the first network load consumes the share link's starting page; later reloads go to page 1.
    private var initialPageConsumed: Boolean = false
    // Live settings snapshot used by scroll-time persistence to read `incognitoMode` synchronously.
    private val latestSettings = MutableStateFlow(AppSettings())
    private val shelfController = BrowseShelfController(
        shelfRepository = shelfRepository,
        scope = viewModelScope,
        ioDispatcher = dispatchers.io,
    )

    val shelfPickerShelves: StateFlow<List<ShelfWithSummary>> get() = shelfController.shelves
    val inspectedShelfIds: StateFlow<Set<String>> get() = shelfController.inspectedShelfIds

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
        mediaActions?.favoriteKeysFlow(siteId) ?: flowOf(emptySet())
        ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptySet(),
    )

    val downloadStates: StateFlow<Map<String, MediaCardDownloadState>> =
        (mediaActions?.downloadStatesFlow(siteId) ?: flowOf(emptyMap()))
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = emptyMap(),
            )

    val actionMessage: StateFlow<String?> = mediaActions?.messages
        ?: MutableStateFlow<String?>(null).asStateFlow()

    private val supportsLanguage: Boolean =
        plugin?.descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true

    private val languageFlow = preferencesRepository.settings
        .map { if (supportsLanguage && siteId != null) it.languageFor(siteId) else ComicLanguage.ALL }
        .distinctUntilChanged()

    private val isSubscribedFlow = if (canSubscribe && querySlug != null && siteId != null) {
        subscriptionRepository.observeIsSubscribed(siteId, querySlug, scope)
    } else {
        flowOf(false)
    }

    private val cachedTagsFlow = siteId?.let { mediaTagCacheRepository?.observeTagsBySite(it) } ?: flowOf(emptyMap())
    private val dictRevisionFlow = tagDictionaryRepository?.observeRevision() ?: flowOf(0L)

    private val readingProgressMapFlow = if (siteId != null) {
        combine(
            historyRepository.observeReadingProgressBySite(siteId),
            historyRepository.observeReadingHistoryBySite(siteId),
        ) { raw, grouped ->
            buildMap {
                raw.forEach { put(it.mediaId, it.progressFraction) }
                grouped.forEach { put(it.workId, it.progressFraction) }
            }
        }
    } else {
        flowOf(emptyMap())
    }

    private val localDataFlow = combine(
        combine(
            siteId?.let { blockedTermsRepository.observeEffectiveTermsBySite(it) } ?: flowOf(emptyList()),
            cachedTagsFlow,
            siteId?.let { historyRepository.observeWatchProgressBySite(it) } ?: flowOf(emptyList()),
            readingProgressMapFlow,
            shelfRepository.observeShelfItemKeys(Shelf.WATCH_LATER_ID),
        ) { blocked, cachedTags, watches, readingMap, watchLater ->
            SiteFeedLocalData(
                blockedTerms = blocked,
                cachedTagsByKey = cachedTags,
                watchProgressMap = watches.associate { it.mediaId to it.progressFraction },
                readingProgressMap = readingMap,
                watchLaterKeys = watchLater,
                isSubscribed = false,
            )
        },
        isSubscribedFlow,
        dictRevisionFlow,
    ) { base, subscribed, rev ->
        base.copy(isSubscribed = subscribed, dictRevision = rev)
    }

    val uiState: StateFlow<SiteFeedUiState> = combine(
        preferencesRepository.settings,
        selectedSort,
        localDataFlow,
        networkState,
    ) { settings, sort, local, net ->
        val descriptor = plugin?.descriptor
        val blockedEnabled = settings.blockedTermsEnabled
        val effectiveLanguage = if (supportsLanguage && siteId != null) settings.languageFor(siteId) else ComicLanguage.ALL
        val baseRequest = buildRequest(sort = sort, language = effectiveLanguage, page = 1, cursor = null)
        val availableSorts = plugin?.feedSource?.supportedSorts(baseRequest)
            ?.takeIf { it.isNotEmpty() }
            ?: descriptor?.feedSorts
            ?: emptyList()

        val matchedSection = descriptor?.sections?.firstOrNull { spec ->
            (!route.section.isNullOrBlank() && spec.id == route.section) ||
                (!route.category.isNullOrBlank() && spec.category == route.category)
        }
        val effectiveKind = routeMediaKind ?: matchedSection?.mediaKind ?: descriptor?.primaryKind ?: MediaKind.VIDEO

        val filteredItems = net.rawItems
            .filter { item ->
                ContentFilter.isAllowed(
                    item = item,
                    blockedTerms = local.blockedTerms,
                    tagDictionary = tagDictionary,
                    extraTags = local.cachedTagsByKey[item.compositeKey].orEmpty(),
                    enabled = blockedEnabled,
                )
            }
            .withLocalizedTags(tagDictionary, settings.translateTags)
        val filteredOutCount = (net.rawItems.size - filteredItems.size).coerceAtLeast(0)

        val resolvedTitle = resolveDisplayTitle(
            explicitTitle = route.title,
            serverTitle = net.serverTitle,
            sectionTitle = matchedSection?.title,
            translateTags = settings.translateTags,
            siteName = descriptor?.displayName ?: siteId?.value ?: route.siteId,
        )
        val resolvedSubtitle = buildList {
            descriptor?.shortName?.let { add(it) }
            if (querySlug != null && scope != SearchScope.ALL) {
                add(scope.displayLabel())
            }
        }.joinToString(" · ").ifBlank { null }

        SiteFeedUiState(
            site = descriptor,
            title = resolvedTitle,
            subtitle = resolvedSubtitle,
            selectedSort = sort,
            availableSorts = availableSorts,
            comicLanguage = effectiveLanguage,
            supportsLanguageFilter = supportsLanguage,
            canSubscribe = canSubscribe,
            isSubscribed = local.isSubscribed,
            effectiveMediaKind = effectiveKind,
            items = filteredItems,
            watchProgressMap = local.watchProgressMap,
            readingProgressMap = local.readingProgressMap,
            watchLaterKeys = local.watchLaterKeys,
            isLoading = net.isLoading,
            isRefreshing = net.isRefreshing,
            isLoadingMore = net.isLoadingMore,
            authGateRequired = net.authGateRequired,
            errorMessage = net.errorMessage,
            paginationErrorMessage = net.paginationErrorMessage,
            hasMore = net.hasMore,
            currentPage = net.currentPage,
            filteredOutCount = filteredOutCount,
            showLimitedTagBlockNotice = shouldShowLimitedTagBlockNotice(
                descriptor = descriptor,
                blockedTermsEnabled = blockedEnabled,
                effectiveBlockedTerms = local.blockedTerms,
            ),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SiteFeedUiState(
            site = plugin?.descriptor,
            title = route.title ?: plugin?.descriptor?.displayName ?: route.siteId,
            isLoading = true,
        ),
    )

    init {
        val targetSiteId = siteId
        val targetSection = route.section?.trim()?.takeIf { it.isNotEmpty() && !it.equals("chapters", ignoreCase = true) }
        if (targetSiteId != null && targetSection != null) {
            viewModelScope.launch {
                preferencesRepository.recordSectionOpen(targetSiteId, targetSection)
            }
        }
        viewModelScope.launch {
            combine(selectedSort, languageFlow) { sort, lang -> sort to lang }
                .distinctUntilChanged()
                .collect { (sort, lang) ->
                    triggerLoad(sort = sort, language = lang, isRefresh = false)
                }
        }
        viewModelScope.launch {
            preferencesRepository.settings.collect { latestSettings.value = it }
        }
    }

    fun selectSort(sort: FeedSort) {
        selectedSort.value = sort
    }

    fun selectLanguage(language: ComicLanguage) {
        val targetId = siteId ?: return
        viewModelScope.launch {
            preferencesRepository.setSiteLanguage(targetId, language)
        }
    }

    fun toggleSubscription() {
        val targetId = siteId ?: return
        val slug = querySlug ?: return
        if (!canSubscribe) return
        val label = route.title?.takeIf { it.isNotBlank() }
            ?: tagDictionary.displayLabel(slug, slug)
        val fallbackUrl = plugin?.descriptor?.baseUrl.orEmpty()
        viewModelScope.launch {
            subscriptionRepository.toggleSubscription(
                TagSubscription(
                    siteId = targetId,
                    slug = slug,
                    label = label,
                    url = fallbackUrl,
                    scope = scope,
                ),
            )
        }
    }

    fun refresh() {
        val targetId = siteId ?: return
        viewModelScope.launch {
            val lang = if (supportsLanguage) {
                preferencesRepository.currentSettings().languageFor(targetId)
            } else {
                ComicLanguage.ALL
            }
            triggerLoad(
                sort = selectedSort.value,
                language = lang,
                isRefresh = networkState.value.rawItems.isNotEmpty(),
            )
        }
    }

    fun loadNextPage() {
        val snap = networkState.value
        if (snap.isLoading || snap.isLoadingMore || snap.authGateRequired || !snap.hasMore) return
        val targetId = siteId ?: return
        val targetPlugin = plugin ?: return

        paginateJob?.cancel()
        paginateJob = viewModelScope.launch {
            networkState.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
            val settings = preferencesRepository.currentSettings()
            val blockedEnabled = settings.blockedTermsEnabled
            val lang = if (supportsLanguage) settings.languageFor(targetId) else ComicLanguage.ALL
            val effectiveBlocked = if (blockedEnabled) {
                withContext(dispatchers.io) { resolveEffectiveBlockedTerms() }
            } else {
                emptyList()
            }
            var currentRaw = snap.rawItems
            var currentPageNum = snap.currentPage
            var nextPageNumber = snap.nextPage ?: (snap.currentPage + 1)
            var nextCursor = snap.nextCursor
            var hasMore = snap.hasMore
            var extraSkips = 0
            var initialVisibleCount = -1

            try {
                while (true) {
                    val request = buildRequest(
                        sort = selectedSort.value,
                        language = lang,
                        page = nextPageNumber,
                        cursor = nextCursor,
                        effectiveBlockedTerms = effectiveBlocked,
                        blockedTermsEnabled = blockedEnabled,
                    )
                    val page = withContext(dispatchers.io) { executeFeedOrSearch(targetPlugin, request) }
                    val merged = mergeUniqueMediaItems(currentRaw, page.items)
                    val progressed = merged.size > currentRaw.size ||
                        (page.nextCursor != null && page.nextCursor != nextCursor)
                    val nextHasMore = page.hasMore && progressed
                    val cachedTags = loadCachedTags(targetId, merged)
                    if (initialVisibleCount < 0) {
                        initialVisibleCount = countAllowed(currentRaw, effectiveBlocked, blockedEnabled, cachedTags)
                    }
                    val visibleAfter = countAllowed(merged, effectiveBlocked, blockedEnabled, cachedTags)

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

                    networkState.update { state ->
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
                networkState.update { state ->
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

    /** Kept for signature compatibility; SiteFeed does not restore scroll anchors so disk writes are skipped. */
    @Suppress("UNUSED_PARAMETER")
    fun saveBrowsePosition(workId: String, throughPage: Int = uiState.value.currentPage) = Unit

    private fun triggerLoad(sort: FeedSort, language: ComicLanguage, isRefresh: Boolean) {
        loadJob?.cancel()
        paginateJob?.cancel()
        loadJob = viewModelScope.launch {
            val targetPlugin = plugin
            val targetId = siteId
            if (targetPlugin == null || targetId == null || (targetPlugin.feedSource == null && targetPlugin.searchSource == null)) {
                networkState.value = SiteFeedNetworkState(
                    isLoading = false,
                    errorMessage = "未找到对应站点或该站点不支持列表浏览",
                )
                return@launch
            }

            networkState.update { current ->
                if (isRefresh && current.rawItems.isNotEmpty()) {
                    current.copy(
                        isRefreshing = true,
                        isLoading = false,
                        errorMessage = null,
                        isLoadingMore = false,
                    )
                } else {
                    SiteFeedNetworkState(isLoading = true)
                }
            }

            try {
                if (targetPlugin.authProvider.requiresAuthGate) {
                    val auth = withContext(dispatchers.io) { targetPlugin.authProvider.currentAuthState() }
                    if (!auth.isAuthenticated) {
                        networkState.value = SiteFeedNetworkState(
                            isLoading = false,
                            authGateRequired = true,
                        )
                        return@launch
                    }
                }

                val settings = preferencesRepository.currentSettings()
                val blockedEnabled = settings.blockedTermsEnabled
                val effectiveBlocked = if (blockedEnabled) {
                    withContext(dispatchers.io) { resolveEffectiveBlockedTerms() }
                } else {
                    emptyList()
                }
                val startPage = if (!isRefresh && !initialPageConsumed) initialPage else 1
                var currentRaw = emptyList<MediaItem>()
                var currentPageNum = startPage
                var nextPageNum: Int? = startPage
                var nextCursor: String? = null
                var hasMore = false
                var serverTitle: String? = null
                var autoSkipped = 0

                while (true) {
                    val pageToLoad = nextPageNum ?: (currentPageNum + 1)
                    val request = buildRequest(
                        sort = sort,
                        language = language,
                        page = pageToLoad,
                        cursor = nextCursor,
                        effectiveBlockedTerms = effectiveBlocked,
                        blockedTermsEnabled = blockedEnabled,
                    )
                    val page = withContext(dispatchers.io) { executeFeedOrSearch(targetPlugin, request) }
                    initialPageConsumed = true
                    val merged = mergeUniqueMediaItems(currentRaw, page.items)
                    val progressed = currentRaw.isEmpty() ||
                        merged.size > currentRaw.size ||
                        (page.nextCursor != null && page.nextCursor != nextCursor)
                    currentRaw = merged
                    currentPageNum = pageToLoad
                    nextPageNum = page.nextPage
                    nextCursor = page.nextCursor
                    hasMore = page.hasMore && progressed
                    if (serverTitle == null) serverTitle = page.title

                    val cachedTags = loadCachedTags(targetId, currentRaw)
                    val visibleCount = countAllowed(currentRaw, effectiveBlocked, blockedEnabled, cachedTags)
                    if (currentRaw.isNotEmpty() && visibleCount == 0 && hasMore && autoSkipped < MAX_AUTO_SKIP_FILTERED_PAGES) {
                        autoSkipped++
                        continue
                    }
                    break
                }

                networkState.value = SiteFeedNetworkState(
                    isLoading = false,
                    isRefreshing = false,
                    authGateRequired = false,
                    rawItems = currentRaw,
                    serverTitle = serverTitle,
                    currentPage = currentPageNum,
                    nextPage = nextPageNum,
                    nextCursor = nextCursor,
                    hasMore = hasMore,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                val isAuth = error.isAuthError()
                networkState.update { current ->
                    if (isRefresh && current.rawItems.isNotEmpty() && !isAuth) {
                        current.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = error.toBrowseErrorMessage(),
                        )
                    } else {
                        SiteFeedNetworkState(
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

    private suspend fun resolveEffectiveBlockedTerms(): Collection<String> {
        val targetId = siteId ?: return emptyList()
        return runCatching {
            blockedTermsRepository.observeEffectiveTermsBySite(targetId).first()
        }.getOrDefault(emptyList())
    }

    private suspend fun executeFeedOrSearch(targetPlugin: SitePlugin, request: FeedRequest) =
        if (!request.query.isNullOrBlank() && targetPlugin.searchSource != null) {
            requireNotNull(targetPlugin.searchSource).search(request)
        } else if (targetPlugin.feedSource != null) {
            requireNotNull(targetPlugin.feedSource).loadFeed(request)
        } else {
            requireNotNull(targetPlugin.searchSource).search(request)
        }

    private fun buildRequest(
        sort: FeedSort,
        language: ComicLanguage,
        page: Int,
        cursor: String?,
        effectiveBlockedTerms: Collection<String> = emptyList(),
        blockedTermsEnabled: Boolean = true,
    ): FeedRequest {
        val matchedSection = plugin?.descriptor?.sections?.firstOrNull { spec ->
            (!route.section.isNullOrBlank() && spec.id == route.section) ||
                (!route.category.isNullOrBlank() && spec.category == route.category)
        }
        val baseFilters = AdvancedSearchFilters(includeTags = routeIncludeTags)
        val filters = if (blockedTermsEnabled) {
            BlockedTermExcludeInjection.apply(
                baseFilters,
                effectiveBlockedTerms,
                tagDictionary,
            )
        } else {
            baseFilters
        }
        return FeedRequest(
            siteId = siteId ?: SiteId.of("unknown"),
            section = route.section,
            category = route.category,
            sort = sort,
            language = language,
            page = page,
            cursor = cursor,
            query = querySlug,
            scope = scope,
            // A share link's media kind wins over the section default (Iwara images vs videos).
            mediaKind = routeMediaKind ?: matchedSection?.mediaKind,
            advancedFilters = filters,
        )
    }

    private fun resolveDisplayTitle(
        explicitTitle: String?,
        serverTitle: String?,
        sectionTitle: String?,
        translateTags: Boolean,
        siteName: String,
    ): String {
        if (!explicitTitle.isNullOrBlank()) {
            return if (translateTags && scope == SearchScope.TAG) {
                tagDictionary.displayLabel(explicitTitle, explicitTitle)
            } else {
                explicitTitle
            }
        }
        if (!serverTitle.isNullOrBlank()) return serverTitle
        if (!sectionTitle.isNullOrBlank()) return sectionTitle
        if (querySlug != null) {
            val label = if (translateTags && scope == SearchScope.TAG) {
                tagDictionary.displayLabel(querySlug, querySlug)
            } else {
                querySlug
            }
            return "${scope.displayLabel()}：$label"
        }
        if (!route.category.isNullOrBlank()) return route.category.orEmpty()
        return siteName
    }

    private data class SiteFeedLocalData(
        val blockedTerms: List<String>,
        val cachedTagsByKey: Map<String, List<TagRef>>,
        val watchProgressMap: Map<String, Float>,
        val readingProgressMap: Map<String, Float>,
        val watchLaterKeys: Set<String>,
        val isSubscribed: Boolean,
        val dictRevision: Long = 0L,
    )
}
