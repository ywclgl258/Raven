package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.SitePacingPolicy
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HostPacerTest {

    @Test
    fun nativeImageSlotMatchesTheOriginalGapAndWaitForEveryHostPolicy() {
        for (mask in 0..7) for (interval in listOf(0L, 59L, 60L, 147L, 500L, 1_000L)) {
            for (sample in listOf(0.0, 0.125, 0.5, 0.985, Math.nextDown(1.0))) {
                val pacing = HostPacer.ImagePacing(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0, interval, sample)
                val gap = pacing.kotlinGap()
                val expected = 125L to (155L + gap)
                assertEquals(expected.takeIf { RustParsers.available }, pacing.nativeReservation(30, 155, 155))
                val idle = 0L to (155L + gap)
                assertEquals(idle.takeIf { RustParsers.available }, pacing.nativeReservation(155, 30, 0))
            }
        }
    }

    private val r34Descriptor = SiteDescriptor(
        id = SiteId.R34V,
        displayName = "Rule34Video",
        primaryKind = MediaKind.VIDEO,
        defaultHost = "rule34video.com",
        networkProfile = SiteNetworkProfile(
            pageIntervalMs = 400L,
            imageIntervalMs = 150L,
            mediaDomains = setOf("cdn.example.com"),
        ),
    )

    @Test
    fun `staggers starts by gap and catches up immediately after idle`() = runTest {
        val pacer = HostPacer(
            clockMs = { currentTime },
            delayFn = { ms -> delay(ms) },
        )

        advanceTimeBy(1_000L)
        assertEquals(0L, pacer.pace("rule34video.com", 400L))
        assertEquals(1_000L, currentTime)

        // Second request immediately after -> waits full 400ms
        val waited2 = pacer.pace("rule34video.com", 400L)
        assertEquals(400L, waited2)
        assertEquals(1_400L, currentTime)

        // Arriving after idle period -> 0 wait
        advanceTimeBy(5_000L)
        assertEquals(0L, pacer.pace("rule34video.com", 400L))
        assertEquals(1L, pacer.waitCount)
    }

    @Test
    fun `concurrent coroutines reserve unique staggered slots without blocking threads`() = runTest {
        val pacer = HostPacer(
            clockMs = { currentTime },
            delayFn = { ms -> delay(ms) },
        )

        val waitResults = (1..5).map {
            async { pacer.pace("rule34video.com", 100L) }
        }.awaitAll()

        assertEquals(listOf(0L, 100L, 200L, 300L, 400L), waitResults.sorted())
        assertEquals(400L, currentTime)
        assertEquals(4L, pacer.waitCount)
    }

    @Test
    fun `cancelling a waiting coroutine aborts cleanly without blocking peers`() = runTest {
        val pacer = HostPacer(
            clockMs = { currentTime },
            delayFn = { ms -> delay(ms) },
        )

        // Slot 0 consumed immediately
        assertEquals(0L, pacer.pace("rule34video.com", 400L))

        var cancelledCaught = false
        val job2 = launch {
            try {
                pacer.pace("rule34video.com", 400L) // waits 400ms
            } catch (_: CancellationException) {
                cancelledCaught = true
            }
        }
        val deferred3 = async {
            pacer.pace("rule34video.com", 400L) // waits 800ms
        }

        runCurrent()
        job2.cancel()
        runCurrent()
        assertTrue(cancelledCaught)

        assertEquals(800L, deferred3.await())
        assertEquals(800L, currentTime)
        assertEquals(2L, pacer.waitCount)
    }

    @Test
    fun `paces page image and R34V media while bypassing CDN and probes`() = runTest {
        val pacer = HostPacer(
            clockMs = { currentTime },
            delayFn = { ms -> delay(ms) },
        )

        // Page request reserves 400ms gap
        assertEquals(0L, pacer.paceForRequest("rule34video.com", "/latest-updates/", SiteRequestKind.PAGE, r34Descriptor))
        // Immediate image on same host waits 400ms (behind page), then sets next slot +150ms
        assertEquals(400L, pacer.paceForRequest("rule34video.com", "/thumbs/cover.webp", SiteRequestKind.IMAGE, r34Descriptor))
        // Next image waits 150ms
        assertEquals(150L, pacer.paceForRequest("rule34video.com", "/thumbs/cover2.jpg", SiteRequestKind.PAGE, r34Descriptor))

        // External CDN and PROBE never wait; MEDIA only joins pacing when SitePacingPolicy opts in.
        assertEquals(0L, pacer.paceForRequest("cdn.example.com", "/video.mp4", SiteRequestKind.IMAGE, r34Descriptor))
        assertEquals(0L, pacer.paceForRequest("rule34video.com", "/latest-updates/", SiteRequestKind.PROBE, r34Descriptor))
        assertEquals(0L, pacer.paceForRequest("rule34video.com", "/get-file/1/", SiteRequestKind.MEDIA, r34Descriptor, SitePacingPolicy.Default))
        assertEquals(
            150L,
            pacer.paceForRequest(
                "rule34video.com",
                "/get-file/1/",
                SiteRequestKind.MEDIA,
                r34Descriptor,
                SitePacingPolicy(paceMediaRequests = true),
            ),
        )
        assertEquals(0L, pacer.paceForRequest("api.github.com", "/releases/latest", SiteRequestKind.API, null))
    }

    @Test
    fun `prunes idle host slots when tracked hosts exceed maxSlots ceiling`() = runTest {
        val pacer = HostPacer(
            clockMs = { currentTime },
            delayFn = { ms -> delay(ms) },
            maxSlots = 8,
        )
        for (i in 1..20) {
            pacer.pace("cdn-$i.example.com", 50L)
            advanceTimeBy(100L)
        }
        assertTrue(
            "Expected bounded host slots <= 8 after idle pruning, got ${pacer.trackedHostCount}",
            pacer.trackedHostCount <= 8,
        )
    }

    @Test
    fun `distinct hosts pace independently`() = runTest {
        val pacer = HostPacer(
            clockMs = { currentTime },
            delayFn = { ms -> delay(ms) },
        )

        assertEquals(0L, pacer.pace("rule34video.com", 400L))
        assertEquals(0L, pacer.pace("hanime1.me", 400L))
        assertEquals(0L, currentTime)
    }

    @Test
    fun `cooldown reschedules queued requests without a burst`() = runTest {
        val pacer = HostPacer(clockMs = { currentTime })
        val host = "example.com"
        val dispatchedAt = mutableListOf<Long>()
        pacer.pace(host, 400L)
        val queued = List(2) {
            launch {
                pacer.pace(host, 400L)
                dispatchedAt += currentTime
            }
        }
        runCurrent()
        advanceTimeBy(100L)
        pacer.penalize(host, 2_000L)
        advanceTimeBy(1_999L)
        assertTrue(dispatchedAt.isEmpty())
        queued.joinAll()
        assertEquals(listOf(2_100L, 2_500L), dispatchedAt)
        assertEquals(2L, pacer.waitCount)
    }

    @Test
    fun `penalize enforces host cooldown and paceForImageWithJitter staggers bursts`() = runTest {
        val pacer = HostPacer(
            clockMs = { currentTime },
            delayFn = { ms -> delay(ms) },
        )

        pacer.penalize("rule34video.com", 4_000L)
        val cooldownWait = pacer.paceForImageWithJitter("rule34video.com", r34Descriptor)
        assertTrue("Expected cooldown wait >= 4000ms, was $cooldownWait", cooldownWait >= 4_000L)

        // Immediately following image request gets jittered interval (150ms ± 25%, floored >= 60ms)
        val secondWait = pacer.paceForImageWithJitter("rule34video.com", r34Descriptor)
        assertTrue("Expected jittered wait >= 60ms, was $secondWait", secondWait >= 60L)
    }

    @Test
    fun `media domain images join pacing only when policy opts in`() = runTest {
        val pacer = HostPacer(
            clockMs = { currentTime },
            delayFn = { ms -> delay(ms) },
        )
        val optIn = SitePacingPolicy(paceImageHosts = true)
        assertEquals(0L, pacer.paceForRequest("cdn.example.com", "/cover.webp", SiteRequestKind.IMAGE, r34Descriptor))
        assertEquals(0L, pacer.paceForRequest("cdn.example.com", "/cover.webp", SiteRequestKind.IMAGE, r34Descriptor, optIn))
        assertEquals(150L, pacer.paceForRequest("cdn.example.com", "/cover2.webp", SiteRequestKind.IMAGE, r34Descriptor, optIn))
        val jitterWait = pacer.paceForImageWithJitter("cdn.example.com", r34Descriptor, optIn)
        assertTrue("Expected site image interval pacing, was $jitterWait", jitterWait >= 100L)
    }

    @Test
    fun `idle host lets a page burst start together then keeps the long-run rate`() = runTest {
        val pacer = HostPacer(clockMs = { currentTime })
        val waits = (1..5).map {
            async { pacer.paceForRequest("rule34video.com", "/latest/", SiteRequestKind.PAGE, r34Descriptor, burstable = true) }
        }.awaitAll()
        // Burst of 3 at 400 ms, then the 4th and 5th wait exactly as the strict schedule's 2nd and 3rd would.
        assertEquals(listOf(0L, 0L, 0L, 400L, 800L), waits.sorted())
    }

    @Test
    fun `account-scoped or write requests never burst`() = runTest {
        val pacer = HostPacer(clockMs = { currentTime })
        val waits = (1..3).map {
            async { pacer.paceForRequest("rule34video.com", "/latest/", SiteRequestKind.API, r34Descriptor) }
        }.awaitAll()
        assertEquals(listOf(0L, 400L, 800L), waits.sorted())
    }

    @Test
    fun `strict sites keep one-at-a-time pacing`() = runTest {
        val pacer = HostPacer(clockMs = { currentTime })
        val strict = r34Descriptor.copy(networkProfile = r34Descriptor.networkProfile.copy(pageIntervalMs = 1_200L))
        val waits = (1..3).map {
            async { pacer.paceForRequest("rule34video.com", "/latest/", SiteRequestKind.API, strict, burstable = true) }
        }.awaitAll()
        assertEquals(listOf(0L, 1_200L, 2_400L), waits.sorted())
        assertEquals(listOf(1, 2, 2, 3), listOf(1_000L, 999L, 501L, 500L).map { HostPacer.pageBurstFor(it) })
    }

    @Test
    fun `a penalized host loses its burst until it has recovered`() = runTest {
        val pacer = HostPacer(clockMs = { currentTime })
        pacer.penalize("rule34video.com", 1_000L)
        val afterCooldown = (1..2).map {
            async { pacer.paceForRequest("rule34video.com", "/latest/", SiteRequestKind.PAGE, r34Descriptor, burstable = true) }
        }.awaitAll()
        assertEquals(listOf(1_000L, 1_400L), afterCooldown.sorted())

        advanceTimeBy(HostPacer.BURST_RECOVERY_MS + 1_000L)
        val recovered = (1..2).map {
            async { pacer.paceForRequest("rule34video.com", "/latest/", SiteRequestKind.PAGE, r34Descriptor, burstable = true) }
        }.awaitAll()
        assertEquals(listOf(0L, 0L), recovered)
    }
}
