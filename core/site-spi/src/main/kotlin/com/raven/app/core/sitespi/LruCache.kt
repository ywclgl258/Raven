package com.raven.app.core.sitespi

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Thread-safe bounded LRU cache with optional per-entry TTL expiration.
 * Replaces ad-hoc `LinkedHashMap` caches previously duplicated across site adapters.
 */
class LruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val ttlMs: Long? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class Entry<V>(
        val value: V,
        val expiresAtMs: Long?,
    )

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(ttlMs == null || ttlMs > 0L) { "ttlMs must be positive when specified" }
    }

    private class InFlightGate {
        val mutex = Mutex()
        var waiters: Int = 0
    }

    private val lock = Any()
    private val inFlight = HashMap<K, InFlightGate>()
    private val map = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean =
            size > maxEntries
    }

    fun get(key: K): V? = synchronized(lock) {
        val entry = map[key] ?: return null
        val expiresAt = entry.expiresAtMs
        if (expiresAt != null && clockMs() >= expiresAt) {
            map.remove(key)
            return null
        }
        entry.value
    }

    fun put(key: K, value: V, customTtlMs: Long? = ttlMs): V? = synchronized(lock) {
        val expiresAt = customTtlMs?.let { clockMs() + it }
        map.put(key, Entry(value, expiresAt))?.value
    }

    fun getOrPut(key: K, compute: () -> V): V {
        get(key)?.let { return it }
        val computed = compute()
        put(key, computed)
        return computed
    }

    /**
     * Cancellation-safe singleflight lookup: concurrent callers for the same missing [key] share one
     * per-key [Mutex] so only the first caller runs [compute]; if that caller is cancelled, the next
     * active waiter computes cleanly in its own coroutine scope.
     */
    suspend fun getOrPutSuspend(key: K, compute: suspend () -> V): V =
        getOrPutSuspend(key, forceRefresh = false, compute)

    /** Refreshes share the key's gate so a slow earlier miss cannot overwrite newer data. */
    suspend fun getOrPutSuspend(key: K, forceRefresh: Boolean, compute: suspend () -> V): V {
        if (!forceRefresh) get(key)?.let { return it }
        val gate = synchronized(lock) {
            inFlight.getOrPut(key) { InFlightGate() }.also { it.waiters++ }
        }
        return try {
            gate.mutex.withLock {
                if (!forceRefresh) get(key)?.let { return@withLock it }
                compute().also { put(key, it) }
            }
        } finally {
            synchronized(lock) {
                gate.waiters--
                if (gate.waiters == 0) {
                    inFlight.remove(key)
                }
            }
        }
    }

    fun remove(key: K): V? = synchronized(lock) {
        map.remove(key)?.value
    }

    fun clear() = synchronized(lock) {
        map.clear()
    }

    fun evictExpired(): Int = synchronized(lock) {
        val now = clockMs()
        var removed = 0
        val iterator = map.entries.iterator()
        while (iterator.hasNext()) {
            val exp = iterator.next().value.expiresAtMs
            if (exp != null && now >= exp) {
                iterator.remove()
                removed++
            }
        }
        removed
    }

    fun size(): Int = synchronized(lock) { map.size }
}
