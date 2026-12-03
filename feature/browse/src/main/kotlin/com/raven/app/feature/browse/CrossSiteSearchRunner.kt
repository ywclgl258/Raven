package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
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
    preferences: PreferencesRepository,
    private val inputState: () -> SearchInputState,
    private val currentGeneration: () -> Long,
    private val sessionStore: SiteSessionStore?,
) {
    private val _state = MutableStateFlow(CrossSiteResultState())
    val state: StateFlow<CrossSiteResultState> = _state.asStateFlow()

    private val requests = CrossSiteSearchRequests(dispatchers, preferences, inputState, sessionStore)
    private val perSiteJobs = mutableMapOf<SiteId, Job>()

    /** Drops all buckets and in-flight work (used by `clearQuery` and mode switches). */
    fun reset() {
        cancelAll()
        _state.value = CrossSiteResultState()
    }

    fun retry(siteId: SiteId) {
        val input = inputState()
        val query = parseSearchTagExclusions(input.submittedQuery.trim().ifBlank { input.query.trim() }).query
        if (query.isEmpty()) return
        val plugin = siteRegistry.get(siteId) ?: return
        if (plugin.searchSource == null) return

        val initial = initialBucket(plugin)
        val existing = _state.value.bucketsBySite[siteId]?.takeIf { it.authEpoch == initial.authEpoch }
        val loading = existing?.copy(status = CrossSiteStatus.LOADING, errorMessage = null, isLoadingMore = false)
        updateBucket(loading ?: initial)
        val sort = input.sort.takeUnless { it == FeedSort.DEFAULT } ?: FeedSort.RELEVANCE
        loadFirstPage(plugin, query, sort, initial, currentGeneration())
    }

    fun loadMore(siteId: SiteId) {
        val query = parseSearchTagExclusions(inputState().submittedQuery.trim()).query
        if (query.isEmpty()) return
        val existing = _state.value.bucketsBySite[siteId] ?: return
        val canContinue = existing.status == CrossSiteStatus.SUCCESS || existing.status == CrossSiteStatus.EMPTY
        if (!canContinue || !existing.hasMore || existing.isLoadingMore) return
        val plugin = siteRegistry.get(siteId) ?: return
        val generation = currentGeneration()
        val epoch = existing.authEpoch
        if (!isCurrent(plugin, generation, epoch)) return
        val requestedSort = _state.value.fetchedSort
            ?: inputState().sort.takeUnless { it == FeedSort.DEFAULT }
            ?: FeedSort.RELEVANCE

        launchSite(plugin, generation, epoch) {
            updateBucket(existing.copy(isLoadingMore = true, errorMessage = null))
            val nextPage = existing.nextPage ?: (existing.currentPage + 1)
            try {
                val page = requests.page(plugin, query, requestedSort, epoch, nextPage, existing.nextCursor)
                    ?: return@launchSite
                ensureActive()
                if (!isCurrent(plugin, generation, epoch)) return@launchSite
                val merged = mergeUniqueMediaItems(existing.items, page.items)
                val progressed = merged.size > existing.items.size ||
                    (page.nextCursor != null && page.nextCursor != existing.nextCursor)
                updateBucket(existing.copy(
                    status = CrossSiteStatus.SUCCESS,
                    items = merged,
                    currentPage = nextPage,
                    nextPage = page.nextPage,
                    nextCursor = page.nextCursor,
                    hasMore = page.hasMore && progressed,
                    isLoadingMore = false,
                    errorMessage = null,
                ))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                ensureActive()
                if (!isCurrent(plugin, generation, epoch)) return@launchSite
                updateBucket(existing.copy(isLoadingMore = false, errorMessage = error.toBrowseErrorMessage()))
            }
        }
    }

    fun start(targetSiteIds: List<SiteId>, query: String, requestedSort: FeedSort, generation: Long) {
        if (generation != currentGeneration()) return
        cancelAll()
        val plugins = targetSiteIds.mapNotNull(siteRegistry::get).filter { it.searchSource != null }
        val initialBuckets = plugins.associate { it.id to initialBucket(it) }
        _state.value = CrossSiteResultState(
            hasSearched = true,
            fetchedSort = requestedSort,
            bucketsBySite = initialBuckets,
        )
        for (plugin in plugins) {
            loadFirstPage(plugin, query, requestedSort, initialBuckets.getValue(plugin.id), generation)
        }
    }

    private fun initialBucket(plugin: SitePlugin) = CrossSiteBucketState(
        site = plugin.descriptor,
        status = CrossSiteStatus.LOADING,
        isDirectorySearch = plugin.searchSource?.isDirectorySearch(SearchScope.ALL) == true,
        authEpoch = sessionStore.browseEpoch(plugin),
    )

    private fun loadFirstPage(
        plugin: SitePlugin,
        query: String,
        sort: FeedSort,
        initial: CrossSiteBucketState,
        generation: Long,
    ) {
        val source = plugin.searchSource ?: return
        val epoch = initial.authEpoch
        launchSite(plugin, generation, epoch) {
            val bucket = try {
                val page = requests.page(plugin, query, sort, epoch, checkAuthentication = true) ?: return@launchSite
                val items = page.items.distinctBy { it.compositeKey }
                initial.copy(
                    status = if (items.isEmpty()) CrossSiteStatus.EMPTY else CrossSiteStatus.SUCCESS,
                    isDirectorySearch = resolveDirectoryResults(source, SearchScope.ALL, items),
                    items = items,
                    nextPage = page.nextPage,
                    nextCursor = page.nextCursor,
                    hasMore = page.hasMore,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                initial.copy(
                    status = if (error.isAuthError()) CrossSiteStatus.AUTH_REQUIRED else CrossSiteStatus.ERROR,
                    errorMessage = error.toBrowseErrorMessage(),
                )
            }
            ensureActive()
            if (isCurrent(plugin, generation, epoch)) updateBucket(bucket)
        }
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

    private fun updateBucket(bucket: CrossSiteBucketState) {
        _state.update { current ->
            val nextMap = LinkedHashMap(current.bucketsBySite)
            nextMap[bucket.site.id] = bucket
            current.copy(bucketsBySite = nextMap)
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
