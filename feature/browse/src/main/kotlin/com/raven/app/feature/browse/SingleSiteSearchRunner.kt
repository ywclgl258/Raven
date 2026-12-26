package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.SearchQueryTerms
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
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
    private val routeEpoch: StateFlow<Long>? = null,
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
            if (!isCurrent(context.plugin, context.generation, context.epoch, context.route)) return@launch
            val loading = _state.value.copy(isLoadingMore = true, paginationErrorMessage = null)
            _state.value = loading
            val cursor = BrowseFeedPaging(
                context.rawItems, context.currentPage, context.nextPage, context.nextCursor, context.hasMore,
            )
            try {
                if (!fetchNextPage(context, cursor)) return@launch
                ensureActive()
                applyPagedResult(context, cursor)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                ensureActive()
                if (!isCurrent(context.plugin, context.generation, context.epoch, context.route)) return@launch
                applyPaginationFailure(context, cursor, error)
            } finally {
                _state.update { if (it === loading) it.copy(isLoadingMore = false) else it }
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
            route = currentRoute(),
            epoch = epoch,
            rawItems = snap.rawItems,
            currentPage = snap.currentPage,
            nextPage = snap.nextPage,
            nextCursor = snap.nextCursor,
            hasMore = snap.hasMore,
        )
    }

    private suspend fun fetchNextPage(context: PaginationContext, cursor: BrowseFeedPaging): Boolean =
        cursor.load(
            PageEpochs(context.generation, context.epoch, context.route),
            current = { epochs(context.plugin) },
            fetch = { page, token ->
                val request = context.baseRequest.copy(page = page, cursor = token)
                withContext(dispatchers.io) {
                    sessionStore.searchAtEpoch(context.plugin, context.epoch, context.searchSource, request)
                }
            },
        ) { page, merged ->
            (context.filters.hasDateFilter && page.items.isNotEmpty() &&
                merged.items.subList(cursor.items.size, merged.items.size).filterSearchDates(context.filters).isEmpty()) ||
                merged.emptyPageHasNext
        }

    private fun applyPagedResult(context: PaginationContext, cursor: BrowseFeedPaging) {
        _state.update { cur ->
            val stillCurrent = isCurrent(context.plugin, context.generation, context.epoch, context.route)
            if (!stillCurrent || cur.siteId != context.siteId) return@update cur
            cur.copy(
                isLoadingMore = false,
                paginationErrorMessage = null,
                rawItems = cursor.items,
                currentPage = cursor.page,
                nextPage = cursor.nextPage,
                nextCursor = cursor.cursor,
                hasMore = cursor.hasMore,
            )
        }
    }

    private fun applyPaginationFailure(context: PaginationContext, cursor: BrowseFeedPaging, error: Throwable) {
        _state.update { cur ->
            if (cur.siteId != context.siteId) return@update cur
            cur.copy(
                isLoadingMore = false,
                rawItems = cursor.items,
                currentPage = cursor.page,
                nextPage = cursor.nextPage,
                nextCursor = cursor.cursor,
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
        val route = currentRoute()
        val initial = SingleSiteResultState(
            siteId = targetSiteId, mediaKind = inputSnapshot.requestMediaKind(plugin), authEpoch = epoch, hasSearched = true,
        )
        searchJob = scope.launch {
            if (!isCurrent(plugin, generation, epoch, route)) return@launch
            val searchSource = plugin?.searchSource
            if (plugin == null || searchSource == null) {
                _state.value = initial.copy(errorMessage = "当前站点暂不支持搜索功能")
                return@launch
            }

            val loading = initial.copy(isLoading = true)
            _state.value = loading

            try {
                val baseRequest = buildSearchRequest(plugin, searchSource, terms, inputSnapshot, siteLanguage)
                if (!baseRequest.hasSearchCriteria(inputSnapshot)) {
                    onDiscoveryFallback()
                    _state.value = initial.copy(hasSearched = false)
                    return@launch
                }
                activeSubmittedRequest = baseRequest

                if (!ensureAuthorized(plugin, initial, generation, epoch, route)) return@launch

                val outcome = collectSearchPages(plugin, searchSource, baseRequest, generation, epoch, route) ?: return@launch
                ensureActive()
                if (!isCurrent(plugin, generation, epoch, route)) return@launch
                val resolved = resolveFallback(plugin, searchSource, baseRequest, outcome, generation, epoch, route)
                if (!isCurrent(plugin, generation, epoch, route)) return@launch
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
                if (!isCurrent(plugin, generation, epoch, route)) return@launch
                val failure = error.recordBrowseFailure("Single-site search failed", networkConnected?.value)
                _state.value = initial.copy(
                    authRequired = failure.authRequired, errorMessage = failure.message, connectionIssue = failure.connectionIssue,
                )
            } finally {
                if (generation == currentGeneration() && activeGeneration == generation) {
                    _state.update { if (it == loading) initial.copy(hasSearched = false) else it }
                }
            }
        }
    }

    /** Returns false when the site requires login and no authenticated state is available. */
    private suspend fun ensureAuthorized(
        plugin: SitePlugin,
        initial: SingleSiteResultState,
        generation: Long,
        epoch: Long,
        route: Long,
    ): Boolean {
        if (!plugin.authProvider.requiresAuthGate) return true
        val auth = withContext(dispatchers.io) { plugin.authProvider.currentAuthState() }
        if (!isCurrent(plugin, generation, epoch, route)) return false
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
        route: Long,
    ): SearchPageOutcome {
        if (outcome.rawItems.isNotEmpty() || outcome.hasMore) return outcome
        val profile = searchSource.searchQueryProfile
        val attempt = fallback.run(
            searchSource, baseRequest.copy(page = 1, cursor = null), profile, SearchFallbackMode.SINGLE_SITE,
        ) { source, request ->
            withContext(dispatchers.io) { sessionStore.searchAtEpoch(plugin, epoch, source, request) }
        }.outcome ?: return outcome
        if (!isCurrent(plugin, generation, epoch, route)) return outcome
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
        route: Long,
    ): SearchPageOutcome? {
        val paging = BrowseFeedPaging(emptyList(), 1, 1, null, false)
        val accepted = paging.load(
            PageEpochs(generation, epoch, route),
            current = { epochs(plugin) },
            fetch = { page, token ->
                val request = baseRequest.copy(page = page, cursor = token)
                withContext(dispatchers.io) { sessionStore.searchAtEpoch(plugin, epoch, searchSource, request) }
            },
        ) { page, merged ->
            (baseRequest.advancedFilters.hasDateFilter && merged.items.isNotEmpty() &&
                merged.items.filterSearchDates(baseRequest.advancedFilters).isEmpty()) ||
                (paging.items.isEmpty() && page.items.isEmpty()) || merged.emptyPageHasNext
        }
        if (!accepted) return null
        return SearchPageOutcome(
            rawItems = paging.items,
            currentPage = paging.page,
            nextPage = paging.nextPage,
            nextCursor = paging.cursor,
            hasMore = paging.hasMore,
            isDirectoryResults = resolveDirectoryResults(searchSource, baseRequest.scope, paging.items),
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
        val route: Long,
        val epoch: Long,
        val rawItems: List<MediaItem>,
        val currentPage: Int,
        val nextPage: Int?,
        val nextCursor: String?,
        val hasMore: Boolean,
    )

    private fun currentRoute(): Long = routeEpoch?.value ?: 0L

    private fun epochs(plugin: SitePlugin) = PageEpochs(currentGeneration(), sessionStore.browseEpoch(plugin), currentRoute())

    private fun isCurrent(plugin: SitePlugin?, generation: Long, epoch: Long, route: Long = currentRoute()): Boolean =
        generation == currentGeneration() && epoch == sessionStore.browseEpoch(plugin) && route == currentRoute()
}
