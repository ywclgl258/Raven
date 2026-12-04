package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.SearchQueryTerms
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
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
    private val sessionStore: SiteSessionStore? = null,
    private val networkConnected: StateFlow<Boolean>? = null,
) {
    private val _state = MutableStateFlow(SingleSiteResultState())
    val state: StateFlow<SingleSiteResultState> = _state.asStateFlow()
    private var searchJob: Job? = null
    private var paginateJob: Job? = null
    private var activeSubmittedRequest: FeedRequest? = null
    private var activeGeneration: Long = 0L

    fun current(): SingleSiteResultState = _state.value.let { snapshot ->
        val plugin = snapshot.siteId?.let(siteRegistry::get)
        snapshot.takeIf { it.authEpoch == sessionStore.browseEpoch(plugin) } ?: SingleSiteResultState(siteId = snapshot.siteId)
    }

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
        val epoch = snap.authEpoch
        if (!isCurrent(plugin, runGeneration, epoch)) return

        paginateJob?.cancel()
        paginateJob = scope.launch {
            if (!isCurrent(plugin, runGeneration, epoch)) return@launch
            _state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
            var currentRaw = snap.rawItems
            var currentPageNum = snap.currentPage
            var nextPage = snap.nextPage
            var nextCursor = snap.nextCursor
            var hasMore = snap.hasMore
            var extraSkips = 0

            try {
                while (true) {
                    if (!isCurrent(plugin, runGeneration, epoch)) return@launch
                    val pageToLoad = nextPage ?: (currentPageNum + 1)
                    val request = baseRequest.copy(page = pageToLoad, cursor = nextCursor)
                    val page = withContext(dispatchers.io) {
                        sessionStore.searchAtEpoch(plugin, epoch, searchSource, request)
                    } ?: return@launch
                    if (!isCurrent(plugin, runGeneration, epoch)) return@launch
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
                        if (!isCurrent(plugin, runGeneration, epoch) || cur.siteId != siteId) return@update cur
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
                if (!isCurrent(plugin, runGeneration, epoch)) return@launch
                _state.update { cur ->
                    if (cur.siteId != siteId) return@update cur
                    cur.copy(
                        isLoadingMore = false,
                        rawItems = currentRaw,
                        currentPage = currentPageNum,
                        nextPage = nextPage,
                        nextCursor = nextCursor,
                        hasMore = hasMore,
                        paginationErrorMessage = error.toBrowseFailure(networkConnected?.value).message,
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
        activeSubmittedRequest = null
        val plugin = siteRegistry.get(targetSiteId)
        val epoch = sessionStore.browseEpoch(plugin)
        val initial = SingleSiteResultState(siteId = targetSiteId, authEpoch = epoch, hasSearched = true)
        searchJob = scope.launch {
            if (!isCurrent(plugin, generation, epoch)) return@launch
            val searchSource = plugin?.searchSource
            if (plugin == null || searchSource == null) {
                _state.value = initial.copy(errorMessage = "当前站点暂不支持搜索功能")
                return@launch
            }

            _state.value = initial.copy(isLoading = true)

            try {
                val baseRequest = buildSearchRequest(plugin, searchSource, terms, inputSnapshot, siteLanguage)
                if (!baseRequest.hasSearchCriteria(inputSnapshot)) {
                    _state.value = initial.copy(hasSearched = false)
                    return@launch
                }
                activeSubmittedRequest = baseRequest

                if (plugin.authProvider.requiresAuthGate) {
                    val auth = withContext(dispatchers.io) { plugin.authProvider.currentAuthState() }
                    if (!isCurrent(plugin, generation, epoch)) return@launch
                    if (!auth.isAuthenticated) {
                        _state.value = initial.copy(authRequired = true)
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
                    val page = withContext(dispatchers.io) {
                        sessionStore.searchAtEpoch(plugin, epoch, searchSource, request)
                    } ?: return@launch
                    if (!isCurrent(plugin, generation, epoch)) return@launch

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
                if (!isCurrent(plugin, generation, epoch)) return@launch
                _state.value = initial.copy(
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
                if (!isCurrent(plugin, generation, epoch)) return@launch
                val failure = error.recordBrowseFailure("Single-site search failed", networkConnected?.value)
                _state.value = initial.copy(
                    authRequired = failure.authRequired, errorMessage = failure.message, connectionIssue = failure.connectionIssue,
                )
            }
        }
    }

    private fun isCurrent(plugin: SitePlugin?, generation: Long, epoch: Long): Boolean =
        generation == currentGeneration() && epoch == sessionStore.browseEpoch(plugin)
}
