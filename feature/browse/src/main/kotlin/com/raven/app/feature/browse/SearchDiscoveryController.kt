package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.BlockedTermExcludeInjection
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Discovery sidebar data: per-site trending works with a 10-minute in-memory cache that
 * respects [PrivateLibraryVisibility] locking and active blocked-term excludes.
 */
data class SiteDiscoverySnapshot(
    val works: List<MediaItem> = emptyList(),
    val isLoading: Boolean = false,
    val fetchedAtMs: Long = 0L,
    val blockedSignature: Int = 0,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class SearchDiscoveryController(
    private val dispatchers: AppDispatchers,
    private val siteRegistry: SiteRegistry,
    private val activeSiteIdFlow: Flow<SiteId>,
    private val visibilityFlow: Flow<PrivateLibraryVisibility?> = flowOf(null),
    private val effectiveBlockedFlow: Flow<List<String>> = flowOf(emptyList()),
    private val tagDictionary: TagDictionary = TagDictionary.default,
) {
    private val cache = ConcurrentHashMap<SiteId, SiteDiscoverySnapshot>()

    fun evictHiddenSites(policy: PrivateLibraryVisibility?) {
        if (policy == null) return
        val iterator = cache.keys.iterator()
        while (iterator.hasNext()) {
            val siteId = iterator.next()
            if (!policy.allowsSite(siteId)) {
                iterator.remove()
            }
        }
    }

    internal fun cachedSiteIdsForTest(): Set<SiteId> = cache.keys.toSet()

    val flow: Flow<SiteDiscoverySnapshot> = combine(
        activeSiteIdFlow,
        visibilityFlow,
        effectiveBlockedFlow,
    ) { siteId, policy, blockedTerms ->
        evictHiddenSites(policy)
        Triple(siteId, policy, blockedTerms)
    }.distinctUntilChanged().flatMapLatest { (siteId, policy, blockedTerms) ->
        flow {
            if (policy != null && !policy.allowsSite(siteId)) {
                emit(SiteDiscoverySnapshot(works = emptyList(), isLoading = false))
                return@flow
            }
            val blockedSig = blockedTerms.hashCode()
            val now = System.currentTimeMillis()
            val cached = cache[siteId]
            if (cached != null &&
                cached.blockedSignature == blockedSig &&
                (now - cached.fetchedAtMs) < SearchViewModel.DISCOVERY_CACHE_TTL_MS
            ) {
                emit(cached)
                return@flow
            }
            val plugin = siteRegistry.get(siteId)
            val canFetch = plugin?.feedSource != null
            if (!canFetch) {
                emit(SiteDiscoverySnapshot(works = emptyList(), isLoading = false, fetchedAtMs = now))
                return@flow
            }
            emit(SiteDiscoverySnapshot(works = cached?.works.orEmpty(), isLoading = true, fetchedAtMs = 0L))
            val excludeTags = BlockedTermExcludeInjection.merge(
                existingExcludeTags = emptyList(),
                effectiveBlockedTerms = blockedTerms,
                tagDictionary = tagDictionary,
            )
            val fetched = withContext(dispatchers.io) {
                fetchWorks(plugin, excludeTags)
            }
            val snapshot = SiteDiscoverySnapshot(
                works = fetched,
                isLoading = false,
                fetchedAtMs = System.currentTimeMillis(),
                blockedSignature = blockedSig,
            )
            if (fetched.isNotEmpty() && policy?.allowsSite(siteId) != false) {
                cache[siteId] = snapshot
            }
            emit(snapshot)
        }
    }

    private suspend fun fetchWorks(
        plugin: SitePlugin,
        excludeTags: List<String>,
    ): List<MediaItem> {
        val siteId = plugin.id
        if (plugin.authProvider.requiresAuthGate) {
            val auth = try {
                plugin.authProvider.currentAuthState()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RavenLog.w("SearchDiscovery", "Auth lookup failed (${error.javaClass.simpleName})")
                null
            }
            if (auth?.isAuthenticated != true) return emptyList()
        }
        try {
            val home = plugin.feedSource?.loadHome(
                language = ComicLanguage.ALL,
                excludeTags = excludeTags,
            )
            if (home != null) {
                val combined = buildList {
                    home.sections.firstOrNull { it.isRanked }?.items?.let(::addAll)
                    home.sections.forEach { addAll(it.items) }
                    addAll(home.heroItems)
                    home.primaryFeedPage?.items?.let(::addAll)
                }
                if (combined.isNotEmpty()) {
                    return combined.distinctBy { it.compositeKey }.take(20)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            RavenLog.w("SearchDiscovery", "Home lookup failed, trying popular feed (${error.javaClass.simpleName})")
        }
        return try {
            val page = plugin.feedSource?.loadFeed(
                FeedRequest(
                    siteId = siteId,
                    sort = FeedSort.POPULAR,
                    page = 1,
                    advancedFilters = AdvancedSearchFilters(excludeTags = excludeTags),
                ),
            )
            page?.items.orEmpty().distinctBy { it.compositeKey }.take(20)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            RavenLog.w("SearchDiscovery", "Popular feed lookup failed (${error.javaClass.simpleName})")
            emptyList()
        }
    }
}
