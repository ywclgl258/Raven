package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.SearchQueryTerms
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SearchSource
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
    private val onDiscoveryFallback: () -> Unit = {},
    private val tagDictionary: TagDictionary = TagDictionary.default,
) {
    private val _state = MutableStateFlow(SingleSiteResultState())
    private val fallback = AdaptiveSearchFallback(tagDictionary)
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

    fun reset(siteId: SiteId?, loading: Boolean = false, mediaKind: MediaKind? = null) {
        cancel()
        activeSubmittedRequest = null
        _state.value = SingleSiteResultState(
            siteId = siteId,
            mediaKind = mediaKind,
            authEpoch = sessionStore.browseEpoch(siteId?.let(siteRegistry::get)),
            hasSearched = loading,
            isLoading = loading,
        )
    }

    fun loadNextPage() {
        val context = paginationContext() ?: return
        paginateJob?.cancel()
        paginateJob = scope.launch {
            if (!isCurrent(context.plugin, context.generation, context.epoch)) return@launch
            _state.update { it.copy(isLoadingMore = true, paginationErrorMessage = null) }
            val cursor = PageCursor(
                rawItems = context.rawItems,
                currentPage = context.currentPage,
                nextPage = context.nextPage,
                nextCursor = context.nextCursor,
                hasMore = context.hasMore,
            )
            try {
                if (!fetchNextPage(context, cursor)) return@launch
                ensureActive()
                applyPagedResult(context, cursor)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                if (!isCurrent(context.plugin, context.generation, context.epoch)) return@launch
                applyPaginationFailure(context, cursor, error)
            }
        }
    }

    /** Resolves every guard for one pagination attempt; null means "nothing to do". */
    private fun paginationContext(): PaginationContext? {
        val snap = _state.value
        val siteId = snap.siteId ?: return null
        if (snap.isLoading || snap.isLoadingMore || snap.authRequired || !snap.hasMore) return null
        val plugin = siteRegistry.get(siteId) ?: return null
        val searchSource = plugin.searchSource ?: return null
        val baseRequest = activeSubmittedRequest ?: return null
        val runGeneration = activeGeneration
        val epoch = snap.authEpoch
        if (!isCurrent(plugin, runGeneration, epoch)) return null
        return PaginationContext(
            siteId = siteId,
            plugin = plugin,
            searchSource = searchSource,
            baseRequest = baseRequest,
            filters = baseRequest.advancedFilters,
            generation = runGeneration,
            epoch = epoch,
            rawItems = snap.rawItems,
            currentPage = snap.currentPage,
            nextPage = snap.nextPage,
            nextCursor = snap.nextCursor,
            hasMore = snap.hasMore,
        )
    }

    /** Pulls the next page, auto-skipping date-filtered pages up to [MAX_AUTO_SKIP_FILTERED_PAGES]. */
    private suspend fun fetchNextPage(context: PaginationContext, cursor: PageCursor): Boolean {
        var extraSkips = 0
        while (true) {
            if (!isCurrent(context.plugin, context.generation, context.epoch)) return false
            val pageToLoad = cursor.nextPage ?: (cursor.currentPage + 1)
            val request = context.baseRequest.copy(page = pageToLoad, cursor = cursor.nextCursor)
            val page = withContext(dispatchers.io) {
                sessionStore.searchAtEpoch(context.plugin, context.epoch, context.searchSource, request)
            } ?: return false
            if (!isCurrent(context.plugin, context.generation, context.epoch)) return false
            cursor.absorb(page, pageToLoad, context.filters)
            val canSkip = cursor.lastPageSkippable && cursor.hasMore && extraSkips < MAX_AUTO_SKIP_FILTERED_PAGES
            if (!canSkip) return true
            extraSkips++
        }
    }

    private fun applyPagedResult(context: PaginationContext, cursor: PageCursor) {
        _state.update { cur ->
            val stillCurrent = isCurrent(context.plugin, context.generation, context.epoch)
            if (!stillCurrent || cur.siteId != context.siteId) return@update cur
            cur.copy(
                isLoadingMore = false,
                paginationErrorMessage = null,
                rawItems = cursor.rawItems,
                currentPage = cursor.currentPage,
                nextPage = cursor.nextPage,
                nextCursor = cursor.nextCursor,
                hasMore = cursor.hasMore,
            )
        }
    }

    private fun applyPaginationFailure(context: PaginationContext, cursor: PageCursor, error: Throwable) {
        _state.update { cur ->
            if (cur.siteId != context.siteId) return@update cur
            cur.copy(
                isLoadingMore = false,
                rawItems = cursor.rawItems,
                currentPage = cursor.currentPage,
                nextPage = cursor.nextPage,
                nextCursor = cursor.nextCursor,
                hasMore = cursor.hasMore,
                paginationErrorMessage = error.toBrowseFailure(networkConnected?.value).message,
            )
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
        val initial = SingleSiteResultState(
            siteId = targetSiteId, mediaKind = inputSnapshot.requestMediaKind(plugin), authEpoch = epoch, hasSearched = true,
        )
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
                    onDiscoveryFallback()
                    _state.value = initial.copy(hasSearched = false)
                    return@launch
                }
                activeSubmittedRequest = baseRequest

                if (!ensureAuthorized(plugin, initial, generation, epoch)) return@launch

                val outcome = collectSearchPages(plugin, searchSource, baseRequest, generation, epoch) ?: return@launch
                ensureActive()
                if (!isCurrent(plugin, generation, epoch)) return@launch
                val resolved = resolveFallback(plugin, searchSource, baseRequest, outcome, generation, epoch)
                if (!isCurrent(plugin, generation, epoch)) return@launch
                _state.value = initial.copy(
                    rawItems = resolved.rawItems,
                    fetchedSort = baseRequest.sort,
                    isDirectoryResults = resolved.isDirectoryResults,
                    currentPage = resolved.currentPage,
                    nextPage = resolved.nextPage,
                    nextCursor = resolved.nextCursor,
                    hasMore = resolved.hasMore,
                    fallbackHint = resolved.fallbackHint,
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

    /** Returns false when the site requires login and no authenticated state is available. */
    private suspend fun ensureAuthorized(
        plugin: SitePlugin,
        initial: SingleSiteResultState,
        generation: Long,
        epoch: Long,
    ): Boolean {
        if (!plugin.authProvider.requiresAuthGate) return true
        val auth = withContext(dispatchers.io) { plugin.authProvider.currentAuthState() }
        if (!isCurrent(plugin, generation, epoch)) return false
        if (auth.isAuthenticated) return true
        _state.value = initial.copy(authRequired = true)
        return false
    }

    /**
     * Layer-1 fallback: retries rewritten queries only when the exact search finished genuinely empty,
     * then locks the matched request so pagination keeps the same variant.
     */
    private suspend fun resolveFallback(
        plugin: SitePlugin,
        searchSource: SearchSource,
        baseRequest: FeedRequest,
        outcome: SearchPageOutcome,
        generation: Long,
        epoch: Long,
    ): SearchPageOutcome {
        if (outcome.rawItems.isNotEmpty() || outcome.hasMore) return outcome
        val profile = searchSource.searchQueryProfile
        val attempt = fallback.run(
            searchSource, baseRequest.copy(page = 1, cursor = null), profile, SearchFallbackMode.SINGLE_SITE,
        ) { source, request ->
            withContext(dispatchers.io) { sessionStore.searchAtEpoch(plugin, epoch, source, request) }
        }.outcome ?: return outcome
        if (!isCurrent(plugin, generation, epoch)) return outcome
        activeSubmittedRequest = attempt.effectiveRequest
        return SearchPageOutcome(
            rawItems = attempt.page.items,
            currentPage = 1,
            nextPage = attempt.page.nextPage,
            nextCursor = attempt.page.nextCursor,
            hasMore = attempt.page.hasMore,
            isDirectoryResults = resolveDirectoryResults(searchSource, baseRequest.scope, attempt.page.items),
            fallbackHint = attempt.fallbackHint,
        )
    }

    /** Fetches search pages, auto-skipping filtered-empty pages up to [MAX_AUTO_SKIP_FILTERED_PAGES]. */
    private suspend fun collectSearchPages(
        plugin: SitePlugin,
        searchSource: SearchSource,
        baseRequest: FeedRequest,
        generation: Long,
        epoch: Long,
    ): SearchPageOutcome? {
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
            } ?: return null
            if (!isCurrent(plugin, generation, epoch)) return null

            val merged = mergeUniqueMediaItems(currentRaw, page.items)
            // A plugin-filtered empty page still makes progress when the site offers a later page.
            val emptyPageHasNext = page.items.isEmpty() && page.nextPage?.let { it > pageToLoad } == true
            val progressed = merged.size > currentRaw.size || emptyPageHasNext ||
                (page.nextCursor != null && page.nextCursor != nextCursor)
            val pluginFilteredEmpty = currentRaw.isEmpty() && page.items.isEmpty()
            currentRaw = merged
            currentPageNum = pageToLoad
            nextPageNum = page.nextPage
            nextCursor = page.nextCursor
            hasMore = page.hasMore && progressed
            isDir = resolveDirectoryResults(searchSource, baseRequest.scope, currentRaw)

            val dateFilteredEmpty = baseRequest.advancedFilters.hasDateFilter && currentRaw.isNotEmpty() &&
                currentRaw.none { it.matchesSearchDate(baseRequest.advancedFilters) }
            if (
                hasMore && autoSkipped < MAX_AUTO_SKIP_FILTERED_PAGES &&
                (dateFilteredEmpty || pluginFilteredEmpty || emptyPageHasNext)
            ) {
                autoSkipped++
                continue
            }
            break
        }

        return SearchPageOutcome(
            rawItems = currentRaw,
            currentPage = currentPageNum,
            nextPage = nextPageNum,
            nextCursor = nextCursor,
            hasMore = hasMore,
            isDirectoryResults = isDir,
        )
    }

    private class SearchPageOutcome(
        val rawItems: List<MediaItem>,
        val currentPage: Int,
        val nextPage: Int?,
        val nextCursor: String?,
        val hasMore: Boolean,
        val isDirectoryResults: Boolean,
        val fallbackHint: String? = null,
    )

    private class PaginationContext(
        val siteId: SiteId,
        val plugin: SitePlugin,
        val searchSource: SearchSource,
        val baseRequest: FeedRequest,
        val filters: AdvancedSearchFilters,
        val generation: Long,
        val epoch: Long,
        val rawItems: List<MediaItem>,
        val currentPage: Int,
        val nextPage: Int?,
        val nextCursor: String?,
        val hasMore: Boolean,
    )

    /** Mutable pagination cursor shared by the fetch loop and the two terminal handlers. */
    private class PageCursor(
        var rawItems: List<MediaItem>,
        var currentPage: Int,
        var nextPage: Int?,
        var nextCursor: String?,
        var hasMore: Boolean,
    ) {
        var lastPageSkippable: Boolean = false

        fun absorb(page: FeedPage, pageToLoad: Int, filters: AdvancedSearchFilters) {
            val previousSize = rawItems.size
            val merged = mergeUniqueMediaItems(rawItems, page.items)
            val emptyPageHasNext = page.items.isEmpty() && page.nextPage?.let { it > pageToLoad } == true
            val progressed = merged.size > previousSize || emptyPageHasNext ||
                (page.nextCursor != null && page.nextCursor != nextCursor)
            lastPageSkippable = (filters.hasDateFilter && page.items.isNotEmpty() &&
                (previousSize until merged.size).none { merged[it].matchesSearchDate(filters) }) ||
                emptyPageHasNext
            rawItems = merged
            currentPage = pageToLoad
            nextPage = page.nextPage
            nextCursor = page.nextCursor
            hasMore = page.hasMore && progressed
        }
    }

    private fun isCurrent(plugin: SitePlugin?, generation: Long, epoch: Long): Boolean =
        generation == currentGeneration() && epoch == sessionStore.browseEpoch(plugin)
}
