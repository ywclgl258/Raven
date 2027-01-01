package com.raven.app.core.network

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorLatencyWeightedSelectorTest {

    @Test
    fun failedProbeKeepsMinWeightAndRecoversOnSuccess() {
        val selector = MirrorLatencyWeightedSelector()
        val failWeight = selector.recordProbe("a.example.com", null)
        assertEquals(MirrorLatencyWeightedSelector.MIN_HOST_WEIGHT, failWeight, 0.0001)
        assertTrue(selector.weightOf("a.example.com") > 0.0)

        selector.recordProbe("b.example.com", 500L)
        selector.recordProbe("c.example.com", 100L)
        assertEquals(
            listOf("c.example.com", "b.example.com", "a.example.com"),
            selector.rankHosts(listOf("a.example.com", "b.example.com", "c.example.com")),
        )

        // Recovery restores inverse-latency weight.
        selector.recordProbe("a.example.com", 50L)
        assertEquals(
            "a.example.com",
            selector.rankHosts(listOf("a.example.com", "b.example.com", "c.example.com")).first(),
        )
    }

    @Test
    fun benchmarkAppliesFastestHostAndRespectsSelectionRevisionGuard() = runBlocking {
        var now = 1_000L
        val router = MirrorLeaseRouter(listOf("slow.example.com", "fast.example.com"), clockMs = { now })
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = SiteId.HANIME1,
                displayName = "TestSite",
                shortName = "Test",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "slow.example.com",
                mirrorHosts = listOf("fast.example.com"),
            )
            override val hostRouter: HostRouter = router
        }
        val registry = SiteRegistry(listOf(plugin))
        val selector = MirrorLatencyWeightedSelector()
        var bumpMidProbe = false

        val fakeClient = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                if (request.url.contains("slow.example.com")) {
                    now += 250L
                    if (bumpMidProbe) selector.bumpSelectionRevision()
                } else {
                    now += 40L
                }
                return SiteHttpResponse(code = 200, finalUrl = request.url, headers = emptyMap(), body = ByteArray(0))
            }
        }
        val proxySelector = SystemProxySelector { null }
        val diagnostics = NetworkDiagnostics(
            httpClient = fakeClient,
            networkMonitor = NetworkMonitor(context = null, proxySelector = proxySelector, connectionPool = ConnectionPool()),
            proxySelector = proxySelector,
            peerTracker = PeerTracker(),
            hostPacer = HostPacer(),
            mediaRedirectCache = MediaRedirectCache(eligible = { false }),
            siteRegistry = registry,
            clockMs = { now },
            weightedSelector = selector,
        )

        val applied = diagnostics.benchmarkCandidateMirrors(SiteId.HANIME1)!!
        assertFalse(applied.skippedDueToRevisionChange)
        assertEquals("fast.example.com", applied.selectedHost)
        assertEquals("fast.example.com", router.diagnostics().activeHost)

        // Reset lease and simulate concurrent manual change during benchmark.
        router.resetLease()
        bumpMidProbe = true
        val skipped = diagnostics.benchmarkCandidateMirrors(SiteId.HANIME1)!!
        assertTrue(skipped.skippedDueToRevisionChange)
        assertNull(skipped.selectedHost)
        assertNull(router.diagnostics().activeHost)
    }
}
