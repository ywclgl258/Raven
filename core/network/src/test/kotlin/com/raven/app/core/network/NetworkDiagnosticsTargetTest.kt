package com.raven.app.core.network

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.test.runTest
import okhttp3.ConnectionPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkDiagnosticsTargetTest {
    private val requests = mutableListOf<SiteHttpRequest>()
    private var proxyLookups = 0
    private val proxy = SystemProxySelector {
        proxyLookups++
        null
    }
    private val monitor = NetworkMonitor(null, proxy, ConnectionPool())
    private fun diagnostics(vararg plugins: SitePlugin) = NetworkDiagnostics(
        httpClient = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                requests += request
                return SiteHttpResponse(204, request.url)
            }
        },
        networkMonitor = monitor,
        proxySelector = proxy,
        peerTracker = PeerTracker(),
        hostPacer = HostPacer(),
        mediaRedirectCache = MediaRedirectCache(eligible = { false }),
        siteRegistry = SiteRegistry(plugins.toList()),
    )
    private fun plugin(id: SiteId, host: String) = object : SitePlugin {
        override val descriptor = SiteDescriptor(id, id.value, primaryKind = MediaKind.VIDEO, defaultHost = host)
    }

    @Test
    fun missingTargetHasNoHostHttpStatusProxyLookupOrProbe() = runTest {
        val diagnostics = diagnostics()
        val snapshot = diagnostics.snapshot(targetUrl = " ")
        val live = diagnostics.diagnose(probeUrl = " ")
        assertEquals(snapshot, live)
        assertNull(live.targetHost)
        assertNull(live.httpStatus)
        assertTrue(live.isConnected)
        assertFalse(live.reachable)
        assertEquals("无目标，未查询代理", live.proxyDescription)
        assertEquals("未找到可供诊断的目标站点地址", live.errorMessage)
        assertFalse(live.toDisplayText().contains("HTTP 200"))
        assertEquals(0, requests.size)
        assertEquals(0, proxyLookups)
    }

    @Test
    fun missingRequestedPluginDoesNotProbeADifferentRegisteredSite() = runTest {
        val diagnostics = diagnostics(plugin(SiteId.IWARA, "one.test"))
        val absent = diagnostics.diagnose(SiteId.R34V)
        assertNull(absent.targetHost)
        assertEquals(SiteId.R34V, absent.siteId)
        assertTrue(requests.isEmpty())
        assertEquals(0, proxyLookups)

        val snapshot = diagnostics.snapshot()
        assertEquals("one.test", snapshot.targetHost)
        assertNull(snapshot.httpStatus)
        assertTrue(snapshot.toDisplayText().contains("尚未实测"))
        assertTrue(requests.isEmpty())
        val longQuery = "q".repeat(5000)
        val explicit = diagnostics.diagnose(SiteId.IWARA, "https://mirror.test/health?value=$longQuery")
        assertFalse(explicit.toDisplayText().contains(longQuery))
        assertEquals("mirror.test", explicit.targetHost)
        assertEquals(204, explicit.httpStatus)
        assertEquals(SiteId.IWARA, requests.single().siteId)
        assertFalse(requests.single().allowCookies)
        assertFalse(requests.single().allowCache)
        assertFalse(requests.single().allowRetry)
    }
}
