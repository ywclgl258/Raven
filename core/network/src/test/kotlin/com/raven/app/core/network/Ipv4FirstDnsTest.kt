package com.raven.app.core.network

import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteRegistry
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import okhttp3.ConnectionPool
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Ipv4FirstDnsTest {

    @Test
    fun routeChangeDoesNotJoinOrCacheAnOldLookup() {
        val old = InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1))
        val fresh = InetAddress.getByAddress(byteArrayOf(2, 2, 2, 2))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val dns = Ipv4FirstDns(Dns {
            if (calls.incrementAndGet() == 1) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                listOf(old)
            } else listOf(fresh)
        })
        val executor = Executors.newSingleThreadExecutor()
        try {
            val first = executor.submit<List<InetAddress>> { dns.lookup("route.example") }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            dns.invalidateAll()
            assertEquals(listOf(fresh), dns.lookup("route.example"))
            release.countDown()
            assertEquals(listOf(old), first.get(3, TimeUnit.SECONDS))
            assertEquals(listOf(fresh), dns.lookup("route.example"))
            assertEquals(2, calls.get())
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun singleEntryCacheIsBoundedAndNeverServesARecordFromTheFuture() {
        val now = AtomicLong(100)
        val calls = AtomicInteger()
        val dns = Ipv4FirstDns(
            delegate = Dns { calls.incrementAndGet(); listOf(InetAddress.getLoopbackAddress()) },
            ttlMs = 10, maxEntries = 1, clockMs = now::get,
        )
        dns.lookup("one.example")
        dns.lookup("two.example")
        assertEquals(1, dns.cachedHostCount)
        dns.lookup("two.example")
        now.set(99)
        dns.lookup("two.example")
        assertEquals(3, calls.get())
    }

    @Test
    fun `orders IPv4 ahead of IPv6 and serves positive hits from TTL cache until invalidated`() {
        val now = AtomicLong(1_000L)
        val lookups = AtomicInteger(0)
        val ipv6 = InetAddress.getByAddress("dual.example", ByteArray(16) { (it + 1).toByte() })
        val ipv4 = InetAddress.getByAddress("dual.example", byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34.toByte()))
        val dns = Ipv4FirstDns(
            delegate = Dns {
                lookups.incrementAndGet()
                listOf(ipv6, ipv4)
            },
            ttlMs = 60_000L,
            clockMs = now::get,
        )

        val first = dns.lookup("Dual.Example")
        assertEquals(listOf(ipv4, ipv6), first)
        assertEquals(1, lookups.get())

        now.addAndGet(30_000L)
        val cached = dns.lookup("dual.example")
        assertEquals(listOf(ipv4, ipv6), cached)
        assertEquals(1, lookups.get())

        // Route invalidation flushes the cache immediately.
        dns.invalidateAll()
        dns.lookup("dual.example")
        assertEquals(2, lookups.get())

        // Expiry triggers a fresh lookup after TTL elapses.
        now.addAndGet(61_000L)
        dns.lookup("dual.example")
        assertEquals(3, lookups.get())
    }

    @Test
    fun `coalesces concurrent in-flight lookups and never caches DNS failures`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger(0)
        val shouldFail = AtomicInteger(1)
        val ipv4 = InetAddress.getByAddress("burst.example", byteArrayOf(1, 1, 1, 1))
        val dns = Ipv4FirstDns(
            delegate = Dns { host ->
                calls.incrementAndGet()
                if (shouldFail.getAndDecrement() > 0) {
                    throw UnknownHostException("Transient DNS miss for $host")
                }
                entered.countDown()
                release.await(3, TimeUnit.SECONDS)
                listOf(ipv4)
            },
            ttlMs = 60_000L,
        )

        try {
            dns.lookup("burst.example")
            fail("Expected UnknownHostException on first transient failure")
        } catch (_: UnknownHostException) {
            // Expected; failure must not be cached.
        }
        assertEquals(0, dns.cachedHostCount)

        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = (1..4).map {
                pool.submit<List<InetAddress>> { dns.lookup("burst.example") }
            }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            release.countDown()
            futures.forEach { future ->
                assertEquals(listOf(ipv4), future.get(3, TimeUnit.SECONDS))
            }
            // 1 failed call + 1 coalesced successful lookup = 2 total delegate calls.
            assertEquals(2, calls.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `imageClient isolates its Dispatcher from page and api clients while sharing ConnectionPool`() {
        val registry = SiteRegistry(emptyList())
        val store = InMemorySiteSessionStore()
        val connectionPool = ConnectionPool(24, 5, TimeUnit.MINUTES)
        val primaryDispatcher = RavenOkHttpPool.createTunedDispatcher()
        val pool = RavenOkHttpPool(
            cacheDir = null,
            connectionPool = connectionPool,
            dispatcher = primaryDispatcher,
            dns = Ipv4FirstDns(Dns { emptyList() }),
            proxySelector = SystemProxySelector(),
            cookieJar = SiteCookieJar(store, registry),
            mediaRedirectCache = MediaRedirectCache(eligible = { false }, rateLimitLog = RateLimitLog()),
            peerTracker = PeerTracker(),
            siteRegistryProvider = { registry },
            sessionStoreProvider = { store },
        )

        assertSame(primaryDispatcher, pool.pageClient.dispatcher)
        assertSame(primaryDispatcher, pool.apiClient.dispatcher)
        assertNotSame(primaryDispatcher, pool.imageClient.dispatcher)
        assertSame(pool.imageDispatcher, pool.imageClient.dispatcher)
        assertSame(connectionPool, pool.pageClient.connectionPool)
        assertSame(connectionPool, pool.imageClient.connectionPool)
    }
}
