package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.SearchQueryTerms
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Single-site search pipeline with bounded auto-skip for date-filtered pages and a submitted
 * request snapshot for pagination.
 */
internal class SingleSiteSearchRunner(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteRegistry: SiteRegistry,
    private val currentGeneration: () -> Long,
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
        val baseRequest = activeSubmittedRequest ?: return
        val filters = baseRequest.advancedFilters
        val runGeneration = activeGeneration
        if (runGeneration != currentGeneration()) return

        paginateJob?.cancel()
        paginateJob = scope.launch {
            if (runGeneration != currentGeneration()) return@launch
            _state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
            var currentRaw = snap.rawItems
            var currentPageNum = snap.currentPage
            var nextPage = snap.nextPage
            var nextCursor = snap.nextCursor
            var hasMore = snap.hasMore
            var extraSkips = 0

            try {
                while (true) {
                    if (runGeneration != currentGeneration()) return@launch
                    val pageToLoad = nextPage ?: (currentPageNum + 1)
                    val request = baseRequest.copy(page = pageToLoad, cursor = nextCursor)
                    val page = withContext(dispatchers.io) { searchSource.search(request) }
                    if (runGeneration != currentGeneration()) return@launch
                    val merged = mergeUniqueMediaItems(currentRaw, page.items)
                    val progressed = merged.size > currentRaw.size ||
                        (page.nextCursor != null && page.nextCursor != nextCursor)
                    val pageFilteredEmpty = filters.hasDateFilter && page.items.isNotEmpty() &&
                        (currentRaw.size until merged.size).none { merged[it].matchesSearchDate(filters) }

                    currentRaw = merged
                    currentPageNum = pageToLoad
                    nextPage = page.nextPage
                    nextCursor = page.nextCursor
                    hasMore = page.hasMore && progressed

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
                            nextPage = nextPage,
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
                        nextPage = nextPage,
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
        terms: SearchQueryTerms,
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
                val baseRequest = buildSingleSiteRequest(plugin, searchSource, terms, inputSnapshot, siteLanguage)
                if (baseRequest.query == null && baseRequest.advancedFilters.isEmpty) {
                    activeSubmittedRequest = null
                    _state.value = SingleSiteResultState(siteId = targetSiteId)
                    return@launch
                }
                activeSubmittedRequest = baseRequest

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

                    if (
                        hasMore && autoSkipped < MAX_AUTO_SKIP_FILTERED_PAGES &&
                        baseRequest.advancedFilters.hasDateFilter && currentRaw.isNotEmpty() &&
                        currentRaw.none { it.matchesSearchDate(baseRequest.advancedFilters) }
                    ) {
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

    private fun buildSingleSiteRequest(
        plugin: SitePlugin,
        searchSource: SearchSource,
        terms: SearchQueryTerms,
        inputSnapshot: SearchInputState,
        siteLanguage: ComicLanguage,
    ): FeedRequest {
        val effectiveScope = searchSource.resolveSearchScope(inputSnapshot.scope)
        val effectiveLanguage = requestLanguage(plugin, inputSnapshot, siteLanguage)
        val nativeSorts = SearchViewModel.resolveNativeSearchSorts(plugin, effectiveScope)
        val requestedSort = if (inputSnapshot.sort == FeedSort.DEFAULT) nativeSorts.first() else inputSnapshot.sort
        val effectiveSort = SearchViewModel.resolveCompatibleServerSort(nativeSorts, requestedSort)
        val supportsExcludeTags = searchSource.supportsExcludeTags(effectiveScope)
        val filters = inputSnapshot.advancedFilters.withExcludeTagSupport(supportsExcludeTags)
        val effectiveFilters = if (supportsExcludeTags && terms.excludeTags.isNotEmpty()) {
            filters.copy(excludeTags = (filters.excludeTags + terms.excludeTags).distinct())
        } else {
            filters
        }
        return FeedRequest(
            siteId = plugin.id,
            category = effectiveFilters.category?.takeIf { it.isNotBlank() },
            sort = effectiveSort,
            language = effectiveLanguage,
            query = terms.query.ifBlank { null },
            scope = effectiveScope,
            advancedFilters = effectiveFilters,
        )
    }
}
