package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.MediaItem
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
        if (plugin.searchSource == null) return

        val initial = initialBucket(plugin, input.scope)
        val existing = _state.value.bucketsBySite[siteId]?.takeIf { it.authEpoch == initial.authEpoch }
        val loading = existing?.copy(
            status = CrossSiteStatus.LOADING, errorMessage = null, connectionIssue = false, isLoadingMore = false,
        )
        updateBucket(loading ?: initial)
        loadFirstPage(plugin, input, initial, currentGeneration())
    }

    fun loadMore(siteId: SiteId) {
        val existing = _state.value.bucketsBySite[siteId] ?: return
        // Paging stays on the variant that produced the bucket (layer-1 fallback lock).
        val input = submittedInput ?: return
        val effectiveInput = existing.effectiveQuery?.let { input.copy(query = it) } ?: input
        val canContinue = existing.status == CrossSiteStatus.SUCCESS || existing.status == CrossSiteStatus.EMPTY
        if (!canContinue || !existing.hasMore || existing.isLoadingMore) return
        val plugin = siteRegistry.get(siteId) ?: return
        val generation = currentGeneration()
        val epoch = existing.authEpoch
        if (!isCurrent(plugin, generation, epoch)) return
        launchSite(plugin, generation, epoch) {
            updateBucket(existing.copy(isLoadingMore = true, errorMessage = null))
            val nextPage = existing.nextPage ?: (existing.currentPage + 1)
            try {
                val page = requests.page(
                    plugin, effectiveInput, epoch,
                    defaultLanguage = submittedSiteLanguages[plugin.id] ?: ComicLanguage.ALL,
                    page = nextPage, cursor = existing.nextCursor,
                )
                if (page == null) {
                    // Epoch mismatch mid-flight: clear the optimistic spinner so the bucket stays retryable.
                    markBucketIdle(siteId)
                    return@launchSite
                }
                ensureActive()
                if (!isCurrent(plugin, generation, epoch)) {
                    markBucketIdle(siteId)
                    return@launchSite
                }
                val merged = mergeUniqueMediaItems(existing.items, page.items)
                val emptyPageHasNext = page.items.isEmpty() && page.nextPage?.let { it > nextPage } == true
                val progressed = merged.size > existing.items.size || emptyPageHasNext ||
                    (page.nextCursor != null && page.nextCursor != existing.nextCursor)
                val bucket = existing.copy(
                    status = if (merged.isEmpty()) CrossSiteStatus.EMPTY else CrossSiteStatus.SUCCESS,
                    items = merged,
                    currentPage = nextPage,
                    nextPage = page.nextPage,
                    nextCursor = page.nextCursor,
                    hasMore = page.hasMore && progressed,
                    isLoadingMore = false,
                    errorMessage = null,
                )
                updateBucket(bucket, appendOnly = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                ensureActive()
                if (!isCurrent(plugin, generation, epoch)) return@launchSite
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
        val initialBuckets = plugins.associate { it.id to initialBucket(it, input.scope) }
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
        launchSite(plugin, generation, epoch) {
            val bucket = try {
                collectFirstPages(plugin, source, input, initial, epoch, generation) ?: return@launchSite
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                ensureActive()
                if (!isCurrent(plugin, generation, epoch)) return@launchSite
                val failure = error.recordBrowseFailure("Cross-site search failed", networkConnected?.value)
                initial.copy(
                    status = if (failure.authRequired) CrossSiteStatus.AUTH_REQUIRED else CrossSiteStatus.ERROR,
                    errorMessage = failure.message,
                    connectionIssue = failure.connectionIssue,
                )
            }
            ensureActive()
            if (!isCurrent(plugin, generation, epoch)) return@launchSite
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
    ): CrossSiteBucketState? {
        val defaultLang = submittedSiteLanguages[plugin.id] ?: ComicLanguage.ALL
        var currentItems = emptyList<MediaItem>()
        var currentPageNum = 1
        var nextPageNum: Int? = 1
        var nextCursor: String? = null
        var hasMore = false
        var autoSkipped = 0

        while (true) {
            val pageToLoad = nextPageNum ?: (currentPageNum + 1)
            val page = requests.page(
                plugin, input, epoch, defaultLanguage = defaultLang,
                page = pageToLoad, cursor = nextCursor, checkAuthentication = pageToLoad == 1,
            ) ?: return null
            ensureActive()
            if (!isCurrent(plugin, generation, epoch)) return null

            val merged = mergeUniqueMediaItems(currentItems, page.items)
            val emptyPageHasNext = page.items.isEmpty() && page.nextPage?.let { it > pageToLoad } == true
            val progressed = merged.size > currentItems.size || emptyPageHasNext ||
                (page.nextCursor != null && page.nextCursor != nextCursor)
            val dateFilteredEmpty = input.advancedFilters.hasDateFilter && merged.isNotEmpty() &&
                merged.none { it.matchesSearchDate(input.advancedFilters) }
            val canSkip = page.hasMore && progressed && autoSkipped < MAX_AUTO_SKIP_FILTERED_PAGES && dateFilteredEmpty
            currentItems = merged
            currentPageNum = pageToLoad
            nextPageNum = page.nextPage
            nextCursor = page.nextCursor
            hasMore = page.hasMore && progressed
            if (!canSkip) break
            autoSkipped++
        }

        if (currentItems.isEmpty() && !hasMore) {
            fallbackBucket(plugin, source, input, defaultLang, initial, epoch, generation)?.let { return it }
        }

        return initial.copy(
            status = if (currentItems.isEmpty()) CrossSiteStatus.EMPTY else CrossSiteStatus.SUCCESS,
            isDirectorySearch = resolveDirectoryResults(source, source.resolveSearchScope(input.scope), currentItems),
            items = currentItems,
            currentPage = currentPageNum,
            nextPage = nextPageNum,
            nextCursor = nextCursor,
            hasMore = hasMore,
        )
    }

    /**
     * Layer-1 fallback for one empty bucket: one rewritten attempt at most, locked into
     * [CrossSiteBucketState.effectiveInput] so "load more" keeps the matched variant.
     */
    private suspend fun fallbackBucket(
        plugin: SitePlugin,
        source: SearchSource,
        input: SearchInputState,
        defaultLanguage: ComicLanguage,
        initial: CrossSiteBucketState,
        epoch: Long,
        generation: Long,
    ): CrossSiteBucketState? {
        coroutineContext.ensureActive()
        val baseRequest = buildSearchRequest(plugin, source, parseSearchTagExclusions(input.query), input, defaultLanguage)
        val attempt = fuzzyFallback.resolve(
            source, baseRequest.copy(page = 1, cursor = null), source.searchQueryProfile, SearchFallbackMode.CROSS_SITE,
        ) { fallbackSource, request -> requests.execute(plugin, fallbackSource, request, epoch) } ?: return null
        coroutineContext.ensureActive()
        if (!isCurrent(plugin, generation, epoch)) return null
        val effectiveQuery = attempt.effectiveRequest?.query ?: input.query
        return initial.copy(
            status = CrossSiteStatus.SUCCESS,
            items = attempt.page.items,
            currentPage = 1,
            nextPage = attempt.page.nextPage,
            nextCursor = attempt.page.nextCursor,
            hasMore = attempt.page.hasMore,
            effectiveQuery = effectiveQuery,
            fallbackHint = attempt.fallbackHint,
        )
    }

    private fun launchSite(
        plugin: SitePlugin,
        generation: Long,
        epoch: Long,
        load: suspend CoroutineScope.() -> Unit,
    ) {
        perSiteJobs[plugin.id]?.cancel()
        perSiteJobs[plugin.id] = scope.launch {
            if (isCurrent(plugin, generation, epoch)) load()
        }
    }

    private fun isCurrent(plugin: SitePlugin, generation: Long, epoch: Long): Boolean =
        generation == currentGeneration() && epoch == sessionStore.browseEpoch(plugin)

    /** Flips only the loading flag so an abandoned request cannot regress a newer bucket snapshot. */
    private fun markBucketIdle(siteId: SiteId) {
        _state.update { current ->
            val bucket = current.bucketsBySite[siteId] ?: return@update current
            if (!bucket.isLoadingMore) return@update current
            current.copy(bucketsBySite = current.bucketsBySite + (siteId to bucket.copy(isLoadingMore = false)))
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
