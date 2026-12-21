package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import okhttp3.Dns

/**
 * DNS resolver that stably orders IPv4 (`Inet4Address`) results ahead of IPv6 (`Inet6Address`),
 * backed by a short-TTL positive memory cache and in-flight lookup deduplication.
 *
 * Prevents dual-stack sites with unreachable AAAA records from exhausting OkHttp's connect timeout
 * before trying IPv4, coalesces concurrent cold-start/cover-burst lookups for the same host, and
 * flushes cached addresses immediately on network/proxy route changes via [invalidateAll].
 */
class Ipv4FirstDns(
    private val delegate: Dns = Dns.SYSTEM,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clockMs: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos) },
) : Dns {

    constructor(delegate: Dns) : this(delegate = delegate, ttlMs = DEFAULT_TTL_MS)

    private data class CacheEntry(
        val addresses: List<InetAddress>,
        val cachedAtMs: Long,
    )

    private class Route {
        val cache = ConcurrentHashMap<String, CacheEntry>()
        val inFlight = ConcurrentHashMap<String, CompletableFuture<List<InetAddress>>>()
    }

    @Volatile private var route = Route()

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val key = hostname.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return order(delegate.lookup(hostname))

        val current = route
        val inFlight = current.inFlight
        if (ttlMs > 0L) {
            val now = clockMs()
            val cached = current.cache[key]
            if (cached != null && (now - cached.cachedAtMs) in 0L until ttlMs) {
                return cached.addresses
            }
        }

        var created: CompletableFuture<List<InetAddress>>? = null
        val future = inFlight.computeIfAbsent(key) {
            CompletableFuture<List<InetAddress>>().also { created = it }
        }
        val owned = created
        if (owned != null) {
            try {
                val resolved = order(delegate.lookup(hostname))
                if (resolved.isNotEmpty() && ttlMs > 0L) {
                    putCached(current, key, resolved, clockMs())
                }
                owned.complete(resolved)
                return resolved
            } catch (error: Throwable) {
                owned.completeExceptionally(error)
                throw error
            } finally {
                inFlight.remove(key, owned)
            }
        }

        return try {
            future.get()
        } catch (error: ExecutionException) {
            when (val cause = error.cause) {
                is UnknownHostException -> throw cause
                is RuntimeException -> throw cause
                is Error -> throw cause
                null -> throw UnknownHostException(hostname)
                else -> throw UnknownHostException(hostname).apply { initCause(cause) }
            }
        }
    }

    /** New callers must neither join a previous route's lookup nor consume its late answer. */
    fun invalidateAll() {
        route = Route()
    }

    internal val cachedHostCount: Int get() = route.cache.size

    private fun putCached(current: Route, key: String, addresses: List<InetAddress>, now: Long) = synchronized(current) {
        val cache = current.cache
        if (cache.size >= maxEntries && !cache.containsKey(key)) {
            val rows = cache.entries.toList()
            val remove = RustParsers.request(609, {
                long(now)
                long(ttlMs)
                int(maxEntries)
                int(rows.size)
                rows.forEach { long(it.value.cachedAtMs) }
            }) {
                indices(rows.size).also { require(rows.size - it.distinct().size < maxEntries) }
            } ?: run {
                val (fresh, stale) = rows.indices.partition { now - rows[it].value.cachedAtMs in 0L until ttlMs }
                val count = if (fresh.size < maxEntries) 0 else fresh.size - (maxEntries.toLong() * 3 / 4).toInt()
                (stale + fresh.sortedBy { rows[it].value.cachedAtMs }.take(count)).toIntArray()
            }
            remove.forEach { cache.remove(rows[it].key) }
        }
        cache[key] = CacheEntry(addresses = addresses, cachedAtMs = now)
    }

    companion object {
        private val startNanos = System.nanoTime()

        const val DEFAULT_TTL_MS: Long = 2L * 60L * 1_000L
        const val DEFAULT_MAX_ENTRIES: Int = 128

        /** Stable sort placing IPv4 addresses ahead of IPv6 while preserving original relative order. */
        fun order(addresses: List<InetAddress>): List<InetAddress> {
            if (addresses.size < 2) return addresses
            return RustParsers.request(608, {
                int(addresses.size)
                addresses.forEach { flag(it is Inet4Address) }
            }) {
                val order = indices(addresses.size)
                require(order.size == addresses.size && order.toSet().size == addresses.size)
                order.map(addresses::get)
            } ?: addresses.sortedBy { if (it is Inet4Address) 0 else 1 }
        }
    }
}
