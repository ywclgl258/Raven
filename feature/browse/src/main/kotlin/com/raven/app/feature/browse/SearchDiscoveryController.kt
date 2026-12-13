package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SiteDiscoveryKey(val siteId: SiteId, val authEpoch: Long)

internal data class SiteDiscoverySnapshot(
    val key: SiteDiscoveryKey,
    val works: List<MediaItem> = emptyList(),
    val isLoading: Boolean = false,
    val fetchedAtMs: Long = 0L,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class SearchDiscoveryController(
    private val dispatchers: AppDispatchers,
    private val siteRegistry: SiteRegistry,
    private val activeSiteIdFlow: Flow<SiteId>,
    private val visibilityFlow: Flow<PrivateLibraryVisibility?> = flowOf(null),
    private val sessionStore: SiteSessionStore? = null,
    private val discoveryVisible: Flow<Boolean> = flowOf(true),
) {
    private val cache = HashMap<SiteDiscoveryKey, SiteDiscoverySnapshot>()

    private data class Target(val key: SiteDiscoveryKey, val policy: PrivateLibraryVisibility?)

    private val targets = combine(activeSiteIdFlow, visibilityFlow, ::Pair)
        .flatMapLatest { (siteId, policy) ->
            sessionStore.browseEpochFlow(siteRegistry.get(siteId))
                .map { Target(SiteDiscoveryKey(siteId, it), policy) }
        }.buffer(0).distinctUntilChanged()

    internal fun cachedSiteIdsForTest(): Set<SiteId> = synchronized(cache) {
        cache.keys.mapTo(HashSet()) { it.siteId }
    }

    fun snapshotFor(siteId: SiteId, snapshot: SiteDiscoverySnapshot): SiteDiscoverySnapshot? =
        snapshot.takeIf { it.key.siteId == siteId && it.key.isCurrent() }

    val flow: Flow<SiteDiscoverySnapshot> = channelFlow {
        var load: Job? = null
        combine(targets, discoveryVisible, ::Pair).collect { (target, visible) ->
            val (key, policy) = target
            if (!key.isCurrent()) return@collect
            // Publish the new site's or account's state even if the previous fetch is still unwinding.
            load?.cancel()
            val cached = cachedSnapshot(key, policy)
            val plugin = siteRegistry.get(key.siteId)
            when {
                !visible || policy?.allowsSite(key.siteId) == false || plugin?.feedSource == null ->
                    send(SiteDiscoverySnapshot(key))
                cached != null && System.currentTimeMillis() - cached.fetchedAtMs < SearchViewModel.DISCOVERY_CACHE_TTL_MS ->
                    send(cached)
                else -> {
                    send(SiteDiscoverySnapshot(key, works = cached?.works.orEmpty(), isLoading = true))
                    load = launch { loadSnapshot(key, plugin)?.let { send(it) } }
                }
            }
        }
    }.buffer(0)

    private fun SiteDiscoveryKey.isCurrent(): Boolean = authEpoch == sessionStore.browseEpoch(siteRegistry.get(siteId))

    private fun cachedSnapshot(key: SiteDiscoveryKey, policy: PrivateLibraryVisibility?): SiteDiscoverySnapshot? =
        synchronized(cache) {
            cache.keys.removeAll { cached ->
                (cached.siteId == key.siteId && cached != key) || policy?.allowsSite(cached.siteId) == false
            }
            cache[key]
        }

    private suspend fun loadSnapshot(key: SiteDiscoveryKey, plugin: SitePlugin): SiteDiscoverySnapshot? {
        val works = withContext(dispatchers.io) { fetchWorks(plugin) }
        if (!key.isCurrent()) return null
        val snapshot = SiteDiscoverySnapshot(key, works = works, fetchedAtMs = System.currentTimeMillis())
        val context = currentCoroutineContext()
        synchronized(cache) {
            context.ensureActive()
            if (works.isNotEmpty()) cache[key] = snapshot
        }
        return snapshot
    }

    private suspend fun fetchWorks(plugin: SitePlugin): List<MediaItem> {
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
            val home = plugin.feedSource?.loadHome(ComicLanguage.ALL)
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
