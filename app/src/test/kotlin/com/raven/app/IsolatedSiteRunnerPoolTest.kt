package com.raven.app

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.WorkDeclaration
import com.raven.app.feature.settings.SiteCodeBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class IsolatedSiteRunnerPoolTest {

    private class FakeWorker(
        val label: String,
        var alive: Boolean = true,
    ) {
        var destroyCount: Int = 0
    }

    @Test
    fun `one-shot operations bypass warm pool while read operations opt in`() {
        listOf("inspect", "inspect-public", "login", WorkDeclaration.INTERACT).forEach { op ->
            assertFalse("Expected $op to remain one-shot", isWarmReusableOperation(op))
        }
        listOf(
            "home",
            "feed",
            "search",
            "search-fuzzy",
            "directory",
            "gallery",
            "image",
            "video",
            "series",
            "novel",
            "volume",
            "chapter",
            WorkDeclaration.COMMENTS,
        ).forEach { op ->
            assertTrue("Expected $op to support warm reuse", isWarmReusableOperation(op))
        }
    }

    @Test
    fun `bundleFingerprint distinguishes entry flags and dex payloads`() {
        val baseA = SiteCodeBundle("com.example.A", byteArrayOf(1, 2, 3), byteArrayOf(4, 5), ownsOrigins = false)
        val sameAsA = SiteCodeBundle("com.example.A", byteArrayOf(1, 2, 3), byteArrayOf(4, 5), ownsOrigins = false)
        val diffEntry = SiteCodeBundle("com.example.B", byteArrayOf(1, 2, 3), byteArrayOf(4, 5), ownsOrigins = false)
        val diffWorker = SiteCodeBundle("com.example.A", byteArrayOf(1, 2, 9), byteArrayOf(4, 5), ownsOrigins = false)
        val diffSite = SiteCodeBundle("com.example.A", byteArrayOf(1, 2, 3), byteArrayOf(4, 9), ownsOrigins = false)
        val diffOrigin = SiteCodeBundle("com.example.A", byteArrayOf(1, 2, 3), byteArrayOf(4, 5), ownsOrigins = true)

        val baseHash = bundleFingerprint(baseA)
        assertEquals(baseHash, bundleFingerprint(sameAsA))
        assertNotEquals(baseHash, bundleFingerprint(diffEntry))
        assertNotEquals(baseHash, bundleFingerprint(diffWorker))
        assertNotEquals(baseHash, bundleFingerprint(diffSite))
        assertNotEquals(baseHash, bundleFingerprint(diffOrigin))
    }

    @Test
    fun `pool checks out exclusively deduplicates same-key checkin and enforces lru cap`() {
        var nowMs = 1_000L
        val destroyed = mutableListOf<String>()
        val pool = WarmWorkerPool<WarmWorkerKey, FakeWorker>(
            maxIdleWorkers = 2,
            idleTimeoutMs = 45_000L,
            clockMs = { nowMs },
            isAlive = { it.alive },
            onDestroy = {
                it.destroyCount += 1
                destroyed += it.label
            },
        )
        val keyA = WarmWorkerKey(SiteId("site_a"), "hash_a", 0L)
        val keyB = WarmWorkerKey(SiteId("site_b"), "hash_b", 0L)
        val keyC = WarmWorkerKey(SiteId("site_c"), "hash_c", 0L)

        val workerA1 = FakeWorker("a1")
        val workerA2 = FakeWorker("a2")
        val workerB = FakeWorker("b")
        val workerC = FakeWorker("c")

        assertEquals(45_000L, pool.checkin(keyA, workerA1))
        assertEquals(1, pool.idleCount())

        // Exclusive checkout prevents concurrent requests from sharing one active socket sequence.
        assertSame(workerA1, pool.checkout(keyA))
        assertNull(pool.checkout(keyA))
        assertEquals(0, pool.idleCount())

        // Concurrent requests finishing for the same key keep only the newest idle worker.
        pool.checkin(keyA, workerA1)
        nowMs += 100L
        pool.checkin(keyA, workerA2)
        assertEquals(1, pool.idleCount())
        assertEquals(listOf("a1"), destroyed)

        // Adding B and C evicts A2 (oldest LRU), leaving B and C.
        nowMs += 100L
        pool.checkin(keyB, workerB)
        assertEquals(2, pool.idleCount())

        nowMs += 100L
        pool.checkin(keyC, workerC)
        assertEquals(2, pool.idleCount())
        assertEquals(listOf("a1", "a2"), destroyed)
        assertNull(pool.checkout(keyA))
        assertSame(workerB, pool.checkout(keyB))
        assertSame(workerC, pool.checkout(keyC))
    }

    @Test
    fun `pool evicts expired auth-changed and dead workers immediately`() {
        var nowMs = 10_000L
        var liveEpoch = 1L
        val pool = WarmWorkerPool<WarmWorkerKey, FakeWorker>(
            maxIdleWorkers = 2,
            idleTimeoutMs = 30_000L,
            clockMs = { nowMs },
            isAlive = { it.alive },
            isKeyValid = { key -> key.authEpoch == liveEpoch },
            onDestroy = { it.destroyCount += 1 },
        )
        val keyA = WarmWorkerKey(SiteId("site_a"), "hash_a", 1L)
        val keyB = WarmWorkerKey(SiteId("site_b"), "hash_b", 1L)

        val workerA = FakeWorker("a")
        val workerB = FakeWorker("b")
        pool.checkin(keyA, workerA)
        nowMs += 10_000L
        pool.checkin(keyB, workerB)

        // Advance past A's 30s TTL while B still has 10s left.
        nowMs += 20_000L
        assertEquals(10_000L, pool.sweepExpired())
        assertEquals(1, workerA.destroyCount)
        assertEquals(0, workerB.destroyCount)
        assertEquals(1, pool.idleCount())

        // Changing authEpoch invalidates B on next checkout/sweep.
        liveEpoch = 2L
        assertNull(pool.checkout(keyB))
        assertEquals(1, workerB.destroyCount)
        assertEquals(0, pool.idleCount())

        // Async binder disconnect evicts idle worker immediately.
        val keyA2 = WarmWorkerKey(SiteId("site_a"), "hash_a", 2L)
        val workerA2 = FakeWorker("a2")
        pool.checkin(keyA2, workerA2)
        assertTrue(pool.evictWorker(workerA2))
        assertFalse(pool.evictWorker(workerA2))
        assertEquals(1, workerA2.destroyCount)
        assertEquals(0, pool.idleCount())
    }
}
