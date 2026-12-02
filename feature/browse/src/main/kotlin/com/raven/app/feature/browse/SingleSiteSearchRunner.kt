package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Single-site search pipeline: first page, "load more" pagination, bounded auto-skip when
 * client-side filters empty an entire page, and request snapshot preservation so mid-scroll edits
 * cannot corrupt pagination.
 */
internal class SingleSiteSearchRunner(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteRegistry: SiteRegistry,
    private val preferences: PreferencesRepository,
    private val blockedTerms: BlockedTermsRepository,
    private val tagDictionary: TagDictionary,
    private val inputState: () -> SearchInputState,
    private val currentGeneration: () -> Long,
    private val mediaTagCache: MediaTagCacheRepository? = null,
) {
    private val _state = MutableStateFlow(SingleSiteResultState())
    val state: StateFlow<SingleSiteResultState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var paginateJob: Job? = null
    private var activeSubmittedRequest: FeedRequest? = null
    private var activeGeneration: Long = 0L

    fun current(): SingleSiteResultState = _state.value

    fun cancel() {
        searchJob?.cancel()
        searchJob = null
        paginateJob?.cancel()
        paginateJob = null
    }

    fun reset(siteId: SiteId?) {
        cancel()
        activeSubmittedRequest = null
        _state.value = SingleSiteResultState(siteId = siteId)
    }

    fun loadNextPage() {
        val snap = _state.value
        val siteId = snap.siteId ?: return
        if (snap.isLoading || snap.isLoadingMore || snap.authRequired || !snap.hasMore) return
        val plugin = siteRegistry.get(siteId) ?: return
        val searchSource = plugin.searchSource ?: return
        val runGeneration = activeGeneration.takeIf { it > 0L } ?: currentGeneration()
        if (runGeneration != currentGeneration()) return

        paginateJob?.cancel()
        paginateJob = scope.launch {
            if (runGeneration != currentGeneration()) return@launch
            _state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
            var currentRaw = snap.rawItems
            var currentPageNum = snap.currentPage
            var nextPageNum = snap.nextPage ?: (snap.currentPage + 1)
            var nextCursor = snap.nextCursor
            var hasMore = snap.hasMore
            var extraSkips = 0
            var initialVisibleCount = -1

            try {
                val settings = preferences.currentSettings()
                val blockedEnabled = settings.blockedTermsEnabled
                val effectiveBlocked = if (blockedEnabled) blockedTerms.observeEffectiveTermsBySite(siteId).first() else emptyList()
                val baseRequest = activeSubmittedRequest ?: buildSingleSiteRequest(
                    plugin = plugin, query = inputState().submittedQuery, page = 1, cursor = null,
                    inputSnapshot = inputState(), siteLanguage = settings.languageFor(siteId),
                    effectiveBlockedTerms = effectiveBlocked, blockedTermsEnabled = blockedEnabled,
                )
                while (true) {
                    if (runGeneration != currentGeneration()) return@launch
                    val request = baseRequest.copy(
                        page = nextPageNum,
                        cursor = nextCursor,
                        advancedFilters = serverExcludeFiltersFor(
                            plugin = plugin,
                            baseFilters = baseRequest.advancedFilters.copy(excludeTags = inputState().advancedFilters.excludeTags),
                            effectiveBlockedTerms = effectiveBlocked,
                            tagDictionary = tagDictionary,
                            blockedTermsEnabled = blockedEnabled,
                        ),
                    )
                    val page = withContext(dispatchers.io) { searchSource.search(request) }
                    if (runGeneration != currentGeneration()) return@launch
                    val merged = mergeUniqueMediaItems(currentRaw, page.items)
                    val progressed = merged.size > currentRaw.size ||
                        (page.nextCursor != null && page.nextCursor != nextCursor)
                    val nextHasMore = page.hasMore && progressed
                    val cachedTags = loadCachedTags(siteId, merged)
                    if (initialVisibleCount < 0) {
                        initialVisibleCount = countVisible(
                            items = currentRaw,
                            blockedTerms = effectiveBlocked,
                            blockedEnabled = blockedEnabled,
                            cachedTags = cachedTags,
                            publishedFrom = baseRequest.advancedFilters.publishedFrom,
                            publishedTo = baseRequest.advancedFilters.publishedTo,
                        )
                    }
                    val visibleAfter = countVisible(
                        items = merged,
                        blockedTerms = effectiveBlocked,
                        blockedEnabled = blockedEnabled,
                        cachedTags = cachedTags,
                        publishedFrom = baseRequest.advancedFilters.publishedFrom,
                        publishedTo = baseRequest.advancedFilters.publishedTo,
                    )

                    currentRaw = merged
                    currentPageNum = nextPageNum
                    nextPageNum = page.nextPage ?: (currentPageNum + 1)
                    nextCursor = page.nextCursor
                    hasMore = nextHasMore

                    val pageAddedRaw = page.items.isNotEmpty()
                    val pageFilteredEmpty = pageAddedRaw && visibleAfter <= initialVisibleCount
                    if (pageFilteredEmpty && hasMore && extraSkips < MAX_AUTO_SKIP_FILTERED_PAGES) {
                        extraSkips++
                        continue
                    }

                    ensureActive()
                    _state.update { cur ->
                        if (cur.siteId != siteId || runGeneration != currentGeneration()) return@update cur
                        cur.copy(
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
                if (runGeneration != currentGeneration()) return@launch
                _state.update { cur ->
                    if (cur.siteId != siteId) return@update cur
                    cur.copy(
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

    fun start(
        targetSiteId: SiteId,
        query: String,
        inputSnapshot: SearchInputState,
        siteLanguage: ComicLanguage,
        generation: Long,
    ) {
        // A stale caller must not cancel the current job nor overwrite the newer result state.
        if (generation != currentGeneration()) return
        searchJob?.cancel()
        paginateJob?.cancel()
        activeGeneration = generation
        searchJob = scope.launch {
            if (generation != currentGeneration()) return@launch
            val plugin = siteRegistry.get(targetSiteId)
            val searchSource = plugin?.searchSource
            if (plugin == null || searchSource == null) {
                _state.value = SingleSiteResultState(
                    siteId = targetSiteId,
                    isLoading = false,
                    hasSearched = true,
                    errorMessage = "当前站点暂不支持搜索功能",
                )
                return@launch
            }

            _state.value = SingleSiteResultState(
                siteId = targetSiteId,
                isLoading = true,
                hasSearched = true,
            )

            try {
                if (plugin.authProvider.requiresAuthGate) {
                    val auth = withContext(dispatchers.io) { plugin.authProvider.currentAuthState() }
                    if (generation != currentGeneration()) return@launch
                    if (!auth.isAuthenticated) {
                        _state.value = SingleSiteResultState(
                            siteId = targetSiteId,
                            isLoading = false,
                            hasSearched = true,
                            authRequired = true,
                        )
                        return@launch
                    }
                }

                val settings = preferences.currentSettings()
                val blockedEnabled = settings.blockedTermsEnabled
                val effectiveBlocked = if (blockedEnabled) {
                    blockedTerms.observeEffectiveTermsBySite(targetSiteId).first()
                } else {
                    emptyList()
                }
                val baseRequest = buildSingleSiteRequest(
                    plugin = plugin,
                    query = query,
                    page = 1,
                    cursor = null,
                    inputSnapshot = inputSnapshot,
                    siteLanguage = siteLanguage,
                    effectiveBlockedTerms = effectiveBlocked,
                    blockedTermsEnabled = blockedEnabled,
                )
                activeSubmittedRequest = baseRequest

                var currentRaw = emptyList<MediaItem>()
                var currentPageNum = 1
                var nextPageNum: Int? = 1
                var nextCursor: String? = null
                var hasMore = false
                var isDir = searchSource.isDirectorySearch(baseRequest.scope)
                var autoSkipped = 0

                while (true) {
                    val pageToLoad = nextPageNum ?: (currentPageNum + 1)
                    val request = baseRequest.copy(page = pageToLoad, cursor = nextCursor)
                    val page = withContext(dispatchers.io) { searchSource.search(request) }
                    if (generation != currentGeneration()) return@launch

                    val merged = mergeUniqueMediaItems(currentRaw, page.items)
                    val progressed = currentRaw.isEmpty() ||
                        merged.size > currentRaw.size ||
                        (page.nextCursor != null && page.nextCursor != nextCursor)
                    currentRaw = merged
                    currentPageNum = pageToLoad
                    nextPageNum = page.nextPage
                    nextCursor = page.nextCursor
                    hasMore = page.hasMore && progressed
                    isDir = resolveDirectoryResults(searchSource, baseRequest.scope, currentRaw)

                    val cachedTags = loadCachedTags(targetSiteId, currentRaw)
                    val visibleCount = countVisible(
                        items = currentRaw,
                        blockedTerms = effectiveBlocked,
                        blockedEnabled = blockedEnabled,
                        cachedTags = cachedTags,
                        publishedFrom = baseRequest.advancedFilters.publishedFrom,
                        publishedTo = baseRequest.advancedFilters.publishedTo,
                    )
                    if (currentRaw.isNotEmpty() && visibleCount == 0 && hasMore && autoSkipped < MAX_AUTO_SKIP_FILTERED_PAGES) {
                        autoSkipped++
                        continue
                    }
                    break
                }

                ensureActive()
                if (generation != currentGeneration()) return@launch
                _state.value = SingleSiteResultState(
                    siteId = targetSiteId,
                    isLoading = false,
                    hasSearched = true,
                    rawItems = currentRaw,
                    fetchedSort = baseRequest.sort,
                    isDirectoryResults = isDir,
                    currentPage = currentPageNum,
                    nextPage = nextPageNum,
                    nextCursor = nextCursor,
                    hasMore = hasMore,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                if (generation != currentGeneration()) return@launch
                _state.value = SingleSiteResultState(
                    siteId = targetSiteId,
                    isLoading = false,
                    hasSearched = true,
                    authRequired = error.isAuthError(),
                    errorMessage = error.toBrowseErrorMessage(),
                )
            }
        }
    }

    private suspend fun loadCachedTags(
        siteId: SiteId,
        items: List<MediaItem>,
    ): Map<String, List<TagRef>> {
        val repo = mediaTagCache ?: return emptyMap()
        if (items.isEmpty()) return emptyMap()
        return BrowseFeedFiltering(repo, dispatchers.io, tagDictionary).loadCachedTags(siteId, items)
    }

    private fun countVisible(
        items: List<MediaItem>,
        blockedTerms: Collection<String>,
        blockedEnabled: Boolean,
        cachedTags: Map<String, List<TagRef>>,
        publishedFrom: String?,
        publishedTo: String?,
    ): Int = items.count { item ->
        ContentFilter.isAllowed(
            item = item,
            blockedTerms = blockedTerms,
            tagDictionary = tagDictionary,
            extraTags = cachedTags[item.compositeKey].orEmpty(),
            enabled = blockedEnabled,
        ) && MediaDateParser.matchesDateRange(
            dateLabel = item.dateLabel,
            publishedFrom = publishedFrom,
            publishedTo = publishedTo,
        )
    }

    private fun buildSingleSiteRequest(
        plugin: SitePlugin,
        query: String,
        page: Int,
        cursor: String?,
        inputSnapshot: SearchInputState,
        siteLanguage: ComicLanguage,
        effectiveBlockedTerms: Collection<String> = emptyList(),
        blockedTermsEnabled: Boolean = true,
    ): FeedRequest {
        val searchSource = plugin.searchSource
        val supportedScopes = searchSource?.supportedScopes ?: setOf(SearchScope.ALL)
        val effectiveScope = if (inputSnapshot.scope in supportedScopes) {
            inputSnapshot.scope
        } else {
            supportedScopes.firstOrNull() ?: SearchScope.ALL
        }
        val effectiveLanguage = requestLanguage(plugin, inputSnapshot, siteLanguage)
        val nativeSorts = SearchViewModel.resolveNativeSearchSorts(plugin, effectiveScope)
        val requestedSort = if (inputSnapshot.sort == FeedSort.DEFAULT) nativeSorts.first() else inputSnapshot.sort
        val effectiveSort = SearchViewModel.resolveCompatibleServerSort(nativeSorts, requestedSort)
        val effectiveFilters = serverExcludeFiltersFor(
            plugin = plugin,
            baseFilters = inputSnapshot.advancedFilters,
            effectiveBlockedTerms = effectiveBlockedTerms,
            tagDictionary = tagDictionary,
            blockedTermsEnabled = blockedTermsEnabled,
        )
        return FeedRequest(
            siteId = plugin.id,
            category = effectiveFilters.category?.takeIf { it.isNotBlank() },
            sort = effectiveSort,
            language = effectiveLanguage,
            page = page,
            cursor = cursor,
            query = query.ifBlank { null },
            scope = effectiveScope,
            advancedFilters = effectiveFilters,
        )
    }
}
