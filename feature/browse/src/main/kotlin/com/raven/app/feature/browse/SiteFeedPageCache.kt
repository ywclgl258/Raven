package com.raven.app.feature.browse

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId

/**
 * Process-wide memory cache of public channel lists so re-entering a channel within a few minutes
 * renders the pages already loaded without a request, like a browser's memory/back-forward cache.
 *
 * Entries live only in memory. Callers never store account-gated, incognito or hidden-site lists;
 * the key carries the session epoch and plugin version, so a login, logout or plugin update can
 * never surface a stale list.
 */
class SiteFeedPageCache(
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    internal data class Key(val firstPage: FeedRequest, val authEpoch: Long, val pluginVersion: Long)

    private class Entry(val state: SiteFeedNetworkState, val savedAtMs: Long)

    private val entries = object : LinkedHashMap<Key, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Entry>?): Boolean = size > MAX_ENTRIES
    }

    internal fun get(key: Key): SiteFeedNetworkState? = synchronized(entries) {
        val entry = entries[key] ?: return null
        if (clockMs() - entry.savedAtMs > TTL_MS) {
            entries.remove(key)
            return null
        }
        entry.state
    }

    internal fun put(key: Key, state: SiteFeedNetworkState) = synchronized(entries) {
        entries[key] = Entry(state.copy(isRefreshing = false, isLoadingMore = false, paginationErrorMessage = null), clockMs())
    }

    fun clearSite(siteId: SiteId) = synchronized(entries) {
        entries.keys.removeAll { it.firstPage.siteId == siteId }
    }

    private companion object {
        const val MAX_ENTRIES = 16
        const val TTL_MS = 10L * 60L * 1_000L
    }
}

/** One channel screen's view of [SiteFeedPageCache] and optional disk [FeedPageSnapshotStore]. */
internal class SiteFeedCacheScope(
    val cache: SiteFeedPageCache? = null,
    val pluginVersion: Long,
    val snapshotStore: FeedPageSnapshotStore? = null,
    val privateLibrary: PrivateLibraryAccess? = null,
)
