package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import javax.net.SocketFactory
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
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
        val original = OkHttpClient()
        assertSame(original, routing.route(original, SiteId.MANGACOPY, api))
        routing.setEnabled(true)
        assertThrows(IOException::class.java) { routing.route(original, SiteId.MANGACOPY, api) }
        assertSame(original, routing.route(original, SiteId.EHENTAI, api))
        routing.setEnabled(false)
        assertSame(original, routing.route(original, SiteId.COPYNOVEL, api))
    }

    @Test
    fun physicalNetworkOwnsDnsAndSocketsUntilRouteChange() {
        val address = InetAddress.getByAddress(byteArrayOf(9, 9, 9, 9))
        val sockets = SocketFactory.getDefault()
        val bound = NetworkBoundClients(sockets, Dns { listOf(InetAddress.getLoopbackAddress(), address) })
        val base = OkHttpClient.Builder().dns { error("unexpected system DNS") }.build()
        val ordinary = base.newBuilder()
            .followRedirects(false)
            .addInterceptor(PublicHttpTransport(base, false) { InMemorySiteSessionStore() })
            .build()
        val routed = bound.clientFor(ordinary)
        assertSame(routed, bound.clientFor(ordinary))
        assertNotSame(routed, bound.clientFor(base))
        assertNotSame(ordinary.connectionPool, routed.connectionPool)
        assertSame(ordinary.dispatcher, routed.dispatcher)
        assertSame(sockets, routed.socketFactory)
        assertEquals(Proxy.NO_PROXY, routed.proxy)
        assertFalse(routed.followRedirects)
        assertFalse(routed.interceptors.any { it is PublicHttpTransport })
        assertTrue(ordinary.interceptors.any { it is PublicHttpTransport })
        assertEquals(listOf(address), routed.dns.lookup(api.host))
        assertThrows(UnknownHostException::class.java) { routed.dns.lookup("example.org") }
        bound.close()
        val call = routed.newCall(Request.Builder().url(api).build())
        assertThrows(IOException::class.java) { call.execute().close() }
    }
}
