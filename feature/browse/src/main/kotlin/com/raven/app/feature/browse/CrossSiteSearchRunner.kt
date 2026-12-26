package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.SearchScope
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
import kotlin.coroutines.coroutineContext

/**
 * Cross-site search pipeline: one concurrent bucket per searchable site (at most
 * [SearchViewModel.MAX_CONCURRENT_CROSS_SITE_SEARCHES] in flight), per-site retry and paged
 * "load more", all guarded by the owning ViewModel's monotonic intent generation so a superseded
 * submit can neither cancel a newer run nor publish stale results.
 *
 * Extracted from [SearchViewModel]; the ViewModel reads [state] into its UI state and keeps thin
 * `retryCrossSite` / `loadMoreCrossSite` delegates.
 */
internal class CrossSiteSearchRunner(
    private val scope: CoroutineScope,
    dispatchers: AppDispatchers,
    private val siteRegistry: SiteRegistry,
    private val currentGeneration: () -> Long,
    private val sessionStore: SiteSessionStore?,
    private val networkConnected: StateFlow<Boolean>?,
    private val onFallback: (SiteId) -> Unit,
    tagDictionary: TagDictionary = TagDictionary.default,
    private val routeEpoch: StateFlow<Long>? = null,
) {
    private val fuzzyFallback = AdaptiveSearchFallback(tagDictionary)
    private val _state = MutableStateFlow(CrossSiteResultState())
    val state: StateFlow<CrossSiteResultState> = _state.asStateFlow()

    private val requests = CrossSiteSearchRequests(dispatchers, sessionStore)
    private val perSiteJobs = mutableMapOf<SiteId, Job>()
    private var submittedInput: SearchInputState? = null
    private var submittedSiteLanguages: Map<SiteId, ComicLanguage> = emptyMap()

    /** Drops all buckets and in-flight work (used by `clearQuery` and mode switches). */
    fun reset() {
        cancelAll()
        submittedInput = null
        submittedSiteLanguages = emptyMap()
        _state.value = CrossSiteResultState()
    }

    fun retry(siteId: SiteId) {
        val input = submittedInput ?: return
        val plugin = siteRegistry.get(siteId) ?: return
        val source = plugin.searchSource ?: return

        val initial = initialBucket(plugin, source.crossSitePreferredScope())
        val existing = _state.value.bucketsBySite[siteId]?.takeIf { it.authEpoch == initial.authEpoch }
        val loading = existing?.copy(
            status = CrossSiteStatus.LOADING, errorMessage = null, connectionIssue = false, isLoadingMore = false,
            effectiveQuery = null, effectiveScope = null, fallbackHint = null,
        )
        updateBucket(loading ?: initial)
        loadFirstPage(plugin, input, initial, currentGeneration())
    }

    fun loadMore(siteId: SiteId) {
        val existing = _state.value.bucketsBySite[siteId] ?: return
        // Paging stays on the variant that produced the bucket (preferred or fallback scope/query lock).
        val input = submittedInput ?: return
        val canContinue = existing.status == CrossSiteStatus.SUCCESS || existing.status == CrossSiteStatus.EMPTY
        if (!canContinue || !existing.hasMore || existing.isLoadingMore) return
        val plugin = siteRegistry.get(siteId) ?: return
        val source = plugin.searchSource ?: return
        val effectiveInput = input.copy(
            query = existing.effectiveQuery ?: input.query,
            scope = existing.effectiveScope ?: source.crossSitePreferredScope(),
        )
        val generation = currentGeneration()
        val epoch = existing.authEpoch
        if (!isCurrent(plugin, generation, epoch)) return
        launchSite(plugin, generation, epoch) { route ->
            updateBucket(existing.copy(isLoadingMore = true, errorMessage = null))
            val paging = BrowseFeedPaging(
                existing.items, existing.currentPage, existing.nextPage, existing.nextCursor, existing.hasMore,
            )
            try {
                val accepted = paging.load(
                    PageEpochs(generation, epoch, route),
                    current = { epochs(plugin) },
                    fetch = { page, token ->
                        requests.page(
                            plugin, effectiveInput, epoch,
                            defaultLanguage = submittedSiteLanguages[plugin.id] ?: ComicLanguage.ALL,
                            page = page, cursor = token,
                        )
                    },
                    maxSkips = 0,
                ) { _, _ -> false }
                ensureActive()
                if (!accepted || !isCurrent(plugin, generation, epoch, route)) {
                    markBucketIdle(siteId)
                    return@launchSite
                }
                val bucket = existing.copy(
                    status = if (paging.items.isEmpty()) CrossSiteStatus.EMPTY else CrossSiteStatus.SUCCESS,
                    items = paging.items,
                    currentPage = paging.page,
                    nextPage = paging.nextPage,
                    nextCursor = paging.cursor,
                    hasMore = paging.hasMore,
                    isLoadingMore = false,
                    errorMessage = null,
                )
                updateBucket(bucket, appendOnly = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                ensureActive()
                if (!isCurrent(plugin, generation, epoch, route)) return@launchSite
                updateBucket(existing.copy(
                    isLoadingMore = false, errorMessage = error.toBrowseFailure(networkConnected?.value).message,
                ))
            }
        }
    }

    fun start(
        selection: CrossSearchSelection,
        input: SearchInputState,
        siteLanguages: Map<SiteId, ComicLanguage>,
        generation: Long,
    ) {
        if (generation != currentGeneration()) return
        cancelAll()
        submittedInput = input
        submittedSiteLanguages = siteLanguages
        val plugins = selection.ids.mapNotNull(siteRegistry::get).filter { it.searchSource != null }
        val initialBuckets = plugins.associate { plugin ->
            plugin.id to initialBucket(plugin, plugin.searchSource?.crossSitePreferredScope() ?: input.scope)
        }
        _state.value = CrossSiteResultState(
            hasSearched = true,
            fetchedSort = input.sort,
            bucketsBySite = initialBuckets,
        )
        for (plugin in plugins) {
            loadFirstPage(plugin, input, initialBuckets.getValue(plugin.id), generation, selection.fallbacks[plugin.id])
        }
    }

    private fun initialBucket(plugin: SitePlugin, scope: SearchScope) = CrossSiteBucketState(
        site = plugin.descriptor,
        status = CrossSiteStatus.LOADING,
        isDirectorySearch = plugin.searchSource?.let { it.isDirectorySearch(it.resolveSearchScope(scope)) } == true,
        authEpoch = sessionStore.browseEpoch(plugin),
    )

    private fun loadFirstPage(
        plugin: SitePlugin,
        input: SearchInputState,
        initial: CrossSiteBucketState,
        generation: Long,
        fallback: SiteId? = null,
    ) {
        val source = plugin.searchSource ?: return
        val epoch = initial.authEpoch
        launchSite(plugin, generation, epoch) { route ->
            val bucket = try {
                collectFirstPages(plugin, source, input, initial, epoch, generation, route) ?: return@launchSite
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                ensureActive()
                if (!isCurrent(plugin, generation, epoch, route)) return@launchSite
                val failure = error.recordBrowseFailure("Cross-site search failed", networkConnected?.value)
                initial.copy(
                    status = if (failure.authRequired) CrossSiteStatus.AUTH_REQUIRED else CrossSiteStatus.ERROR,
                    errorMessage = failure.message,
                    connectionIssue = failure.connectionIssue,
                )
            }
            ensureActive()
            if (!isCurrent(plugin, generation, epoch, route)) return@launchSite
            updateBucket(bucket, appendOnly = false)
            if (bucket.failed && fallback != null && fallback !in _state.value.bucketsBySite) onFallback(fallback)
        }
    }

    /** Loads page 1 and skips filtered-empty pages up to [MAX_AUTO_SKIP_FILTERED_PAGES], matching single-site. */
    private suspend fun CoroutineScope.collectFirstPages(
        plugin: SitePlugin,
        source: SearchSource,
        input: SearchInputState,
        initial: CrossSiteBucketState,
        epoch: Long,
        generation: Long,
        route: Long,
    ): CrossSiteBucketState? {
        val defaultLang = submittedSiteLanguages[plugin.id] ?: ComicLanguage.ALL
        val primaryScope = source.crossSitePreferredScope()
        val siteInput = input.copy(scope = primaryScope)
        val paging = BrowseFeedPaging(emptyList(), 1, 1, null, false)
        val accepted = paging.load(
            PageEpochs(generation, epoch, route),
            current = { epochs(plugin) },
            fetch = { page, token ->
                requests.page(
                    plugin, siteInput, epoch, defaultLanguage = defaultLang,
                    page = page, cursor = token, checkAuthentication = page == 1,
                )
            },
        ) { _, merged ->
            input.advancedFilters.hasDateFilter && merged.items.isNotEmpty() &&
                merged.items.filterSearchDates(input.advancedFilters).isEmpty()
        }
        if (!accepted) return null
        if (paging.items.isEmpty() && !paging.hasMore) {
            fallbackBucket(plugin, source, input, defaultLang, initial, epoch, generation, route)?.let { return it }
        }

        return initial.copy(
            status = if (paging.items.isEmpty()) CrossSiteStatus.EMPTY else CrossSiteStatus.SUCCESS,
            isDirectorySearch = resolveDirectoryResults(source, source.resolveSearchScope(primaryScope), paging.items),
            items = paging.items,
            currentPage = paging.page,
            nextPage = paging.nextPage,
            nextCursor = paging.cursor,
            hasMore = paging.hasMore,
        )
    }

    /**
     * Empty cross-site bucket recovery: one rewritten keyword candidate when eligible, then one
     * plain keyword retry with the original query if the rewrite did not hit. The matched scope
     * and query are locked into the bucket so "load more" keeps the variant.
     */
    private suspend fun fallbackBucket(
        plugin: SitePlugin,
        source: SearchSource,
        input: SearchInputState,
        defaultLanguage: ComicLanguage,
        initial: CrossSiteBucketState,
        epoch: Long,
        generation: Long,
        route: Long,
    ): CrossSiteBucketState? {
        coroutineContext.ensureActive()
        val keywordScope = source.crossSiteKeywordScope()
        val baseRequest = buildSearchRequest(
            plugin, source, input.terms,
            input.copy(scope = keywordScope), defaultLanguage,
        ).copy(page = 1, cursor = null)
        val profile = source.searchQueryProfile
        val fallback = fuzzyFallback.run(
            source, baseRequest, profile, SearchFallbackMode.CROSS_SITE,
        ) { fallbackSource, request -> requests.execute(plugin, fallbackSource, request, epoch) }
        coroutineContext.ensureActive()
        if (!isCurrent(plugin, generation, epoch, route)) return null
        val attempt = fallback.outcome
        if (attempt != null) {
            return fallbackBucketState(
                source = source,
                initial = initial,
                scope = keywordScope,
                page = attempt.page,
                effectiveQuery = attempt.effectiveRequest?.query ?: input.query,
                fallbackHint = attempt.fallbackHint,
            )
        }
        // A rewritten candidate missed or none existed: retry the original query once as a plain
        // keyword search after an empty tag search. Meanwhile a failed rewrite request (network or
        // parse failure) is not retried and keyword-only sites never repeat the identical ALL search.
        val canRetryOriginal = !fallback.failed && source.crossSitePreferredScope() != keywordScope &&
            !baseRequest.query.isNullOrBlank()
        if (canRetryOriginal) {
            val page = requests.execute(plugin, source, baseRequest, epoch) ?: return null
            coroutineContext.ensureActive()
            if (!isCurrent(plugin, generation, epoch, route)) return null
            if (page.items.isNotEmpty() || page.hasMore) {
                return fallbackBucketState(
                    source = source,
                    initial = initial,
                    scope = keywordScope,
                    page = page,
                    effectiveQuery = null,
                    fallbackHint = null,
                )
            }
        }
        return null
    }

    private fun fallbackBucketState(
        source: SearchSource,
        initial: CrossSiteBucketState,
        scope: SearchScope,
        page: FeedPage,
        effectiveQuery: String?,
        fallbackHint: String?,
    ): CrossSiteBucketState = initial.copy(
        status = if (page.items.isEmpty()) CrossSiteStatus.EMPTY else CrossSiteStatus.SUCCESS,
        isDirectorySearch = resolveDirectoryResults(source, scope, page.items),
        items = page.items,
        currentPage = 1,
        nextPage = page.nextPage,
        nextCursor = page.nextCursor,
        hasMore = page.hasMore,
        effectiveQuery = effectiveQuery,
        effectiveScope = scope,
        fallbackHint = fallbackHint,
    )

    private fun launchSite(
        plugin: SitePlugin,
        generation: Long,
        epoch: Long,
        load: suspend CoroutineScope.(Long) -> Unit,
    ) {
        val route = currentRoute()
        perSiteJobs[plugin.id]?.cancel()
        perSiteJobs[plugin.id] = scope.launch {
            if (isCurrent(plugin, generation, epoch, route)) load(route)
            ensureActive()
            if (generation == currentGeneration() && !isCurrent(plugin, generation, epoch, route)) {
                markBucketIdle(plugin.id)
            }
        }
    }

    private fun currentRoute(): Long = routeEpoch?.value ?: 0L

    private fun epochs(plugin: SitePlugin) = PageEpochs(currentGeneration(), sessionStore.browseEpoch(plugin), currentRoute())

    private fun isCurrent(plugin: SitePlugin, generation: Long, epoch: Long, route: Long = currentRoute()): Boolean =
        generation == currentGeneration() && epoch == sessionStore.browseEpoch(plugin) && route == currentRoute()

    /** Clear only the pending state, retaining cards from earlier accepted pages. */
    private fun markBucketIdle(siteId: SiteId) {
        _state.update { current ->
            val bucket = current.bucketsBySite[siteId] ?: return@update current
            val status = if (bucket.status == CrossSiteStatus.LOADING) CrossSiteStatus.IDLE else bucket.status
            current.copy(bucketsBySite = current.bucketsBySite + (siteId to bucket.copy(status = status, isLoadingMore = false)))
        }
    }

    private fun updateBucket(bucket: CrossSiteBucketState, appendOnly: Boolean = false) {
        _state.update { current ->
            val before = current.bucketsBySite[bucket.site.id]?.items.orEmpty()
            val order = current.resultOrder
            // Preserve the reading position as slower sites and additional pages arrive.
            val nextOrder = when {
                before === bucket.items || bucket.isDirectorySearch -> order
                appendOnly -> order + bucket.items.drop(before.size).map { it.browseKey }
                else -> (order - before.map { it.browseKey }.toSet()) + bucket.items.map { it.browseKey }
            }
            current.copy(
                bucketsBySite = current.bucketsBySite + (bucket.site.id to bucket),
                resultOrder = nextOrder,
            )
        }
    }

    fun cancelAll() {
        perSiteJobs.values.forEach { it.cancel() }
        perSiteJobs.clear()
        _state.update { current ->
            if (current.bucketsBySite.values.none { it.status == CrossSiteStatus.LOADING || it.isLoadingMore }) {
                current
            } else {
                current.copy(
                    bucketsBySite = current.bucketsBySite.mapValues { (_, bucket) ->
                        bucket.copy(
                            status = if (bucket.status == CrossSiteStatus.LOADING) CrossSiteStatus.IDLE else bucket.status,
                            isLoadingMore = false,
                        )
                    },
                )
            }
        }
    }
}
