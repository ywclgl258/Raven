package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyDirectNetworkTest {
    private val api = "https://${CopyAppProtocol.COPY_API_HOSTS.first()}/api/v3/books".toHttpUrl()

    @Test
    fun directRequiresBothSiteAndDestination() {
        for (site in listOf(SiteId.MANGACOPY, SiteId.COPYNOVEL)) {
            assertFalse(useCopyDirect(false, site, api))
            for (domain in CopyAppProtocol.COPY_API_HOSTS + CopyAppProtocol.COPY_MIRROR_HOSTS) {
                assertTrue(useCopyDirect(true, site, "https://$domain/".toHttpUrl()))
            }
            assertTrue(useCopyDirect(true, site, "https://image.mangafunb.fun/page".toHttpUrl()))
            for (url in listOf(
                "https://mangafunb.fun.example.org", "https://othermangafunb.fun",
                "https://www.mangacopy.com.example.org", "https://example.org",
                "http://www.mangacopy.com", "https://www.mangacopy.com:8443",
            )) assertFalse(useCopyDirect(true, site, url.toHttpUrl()))
        }
        for (site in SiteId.ALL_LIVE - listOf(SiteId.MANGACOPY, SiteId.COPYNOVEL)) {
            assertFalse(useCopyDirect(true, site, api))
        }
        assertFalse(useCopyDirect(true, null, api))
    }

    @Test
    fun directUnavailableDoesNotSwitchNetworkOrAffectUnrelatedRequests() {
        val routing = CopyDirectNetwork(null) {}
        val original = RavenHttpClient()
        assertSame(original, routing.route(original, SiteId.MANGACOPY, api))
        routing.setEnabled(true)
        assertThrows(IOException::class.java) { routing.route(original, SiteId.MANGACOPY, api) }
        assertSame(original, routing.route(original, SiteId.EHENTAI, api))
        routing.setEnabled(false)
        assertSame(original, routing.route(original, SiteId.COPYNOVEL, api))
    }

    @Test
    fun onlyAValidatedNonVpnNetworkMayCarryTheDirectRoute() {
        assertNull(
            "a VPN network must never carry the direct route",
            directNetworkPriority(vpn = true, internet = true, validated = true, ethernet = true, wifi = true, cellular = true),
        )
        assertNull(
            "an unvalidated network must never carry the direct route",
            directNetworkPriority(vpn = false, internet = true, validated = false, ethernet = true, wifi = false, cellular = false),
        )
        assertNull(
            "a network without internet must never carry the direct route",
            directNetworkPriority(vpn = false, internet = false, validated = true, ethernet = false, wifi = true, cellular = false),
        )
        assertNull(
            "an unknown transport must never carry the direct route",
            directNetworkPriority(vpn = false, internet = true, validated = true, ethernet = false, wifi = false, cellular = false),
        )
        val ethernet = directNetworkPriority(vpn = false, internet = true, validated = true, ethernet = true, wifi = false, cellular = false)
        val wifi = directNetworkPriority(vpn = false, internet = true, validated = true, ethernet = false, wifi = true, cellular = false)
        val cellular = directNetworkPriority(vpn = false, internet = true, validated = true, ethernet = false, wifi = false, cellular = true)
        assertEquals(0, ethernet)
        assertEquals(1, wifi)
        assertEquals(2, cellular)
        assertTrue("ethernet must win over Wi-Fi", requireNotNull(ethernet) < requireNotNull(wifi))
        assertTrue("Wi-Fi must win over mobile", wifi < requireNotNull(cellular))
    }

    @Test
    fun aSwitchedDirectNetworkStopsItsOwnRequestsWithoutTouchingTheNetwork() {
        val bound = NetworkBoundClients(
            42L,
            Dns { listOf(InetAddress.getLoopbackAddress()) },
        )
        val client = bound.clientFor(RavenHttpClient())
        bound.close()
        val request = Request.Builder().url("https://api.copy4000.com/api").build()
        val error = assertThrows(IOException::class.java) { client.open(request).execute().close() }
        assertTrue("the stale route must fail with a recognisable error: " + error.message, error.message.orEmpty().contains("拷贝直连"))
    }

    @Test
    fun physicalNetworkOwnsDnsAndSocketsUntilRouteChange() {
        val address = InetAddress.getByAddress(byteArrayOf(9, 9, 9, 9))
        val bound = NetworkBoundClients(42L, Dns { listOf(InetAddress.getLoopbackAddress(), address) })
        val base = RavenHttpClient(dns = Dns { error("unexpected system DNS") })
        val ordinary = base.copy(followRedirects = false, cookieEpochGuard = true)
        val routed = bound.clientFor(ordinary)
        assertSame(routed, bound.clientFor(ordinary))
        assertNotSame(routed, bound.clientFor(base))
        assertEquals(42L, routed.networkHandle)
        assertTrue(routed.directRouteOnly)
        assertTrue(routed.isolated)
        assertEquals(Proxy.NO_PROXY, routed.proxy)
        assertFalse(routed.followRedirects)
        assertNull(routed.cache)
        assertEquals(listOf(address), routed.dns.lookup(api.host))
        assertThrows(UnknownHostException::class.java) { routed.dns.lookup("example.org") }
        bound.close()
        val call = routed.open(Request.Builder().url(api).build())
        assertThrows(IOException::class.java) { call.execute().close() }
    }
}
