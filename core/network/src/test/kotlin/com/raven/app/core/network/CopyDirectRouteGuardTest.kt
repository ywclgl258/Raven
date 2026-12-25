package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * A direct-route request must stay inside the allow-listed hosts. The guard is verified with a
 * stubbed [RavenHttpClient.dispatchSingleHop], so no socket is opened and the next hop is never requested.
 */
class CopyDirectRouteGuardTest {
    private val siteId = SiteId.MANGACOPY
    private val allowed = CopyAppProtocol.COPY_API_HOSTS.first()
    private val foreign = "hanime1.me"

    private class TerminalClient(
        private val code: Int,
        private val location: String?,
        directRouteClosed: (() -> Boolean)? = null,
    ) : RavenHttpClient(
        followRedirects = false,
        followSslRedirects = false,
        directRouteOnly = true,
        directRouteClosed = directRouteClosed,
    ) {
        val requested: MutableList<String> = mutableListOf()

        override fun dispatchSingleHop(
            call: RavenHttpCall,
            request: Request,
            body: ByteArray,
            readMs: Int,
            deadlineNanos: Long?,
            allowRedirects: Boolean,
        ): Response {
            requested += request.url.toString()
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .apply { if (location != null) header("Location", location) }
                .body("".toResponseBody())
                .build()
        }
    }

    private fun tagged(url: String, id: SiteId? = siteId): Request = Request.Builder()
        .url(url)
        .tag(
            SiteRequestTag::class.java,
            SiteRequestTag(id, SiteHttpRequest(url = url, siteId = id, kind = SiteRequestKind.API)),
        )
        .build()

    @Test
    fun aRedirectOutsideTheAllowListStopsTheDirectRequest() {
        val client = TerminalClient(302, "https://$foreign/watch")
        val error = assertThrows(IOException::class.java) {
            client.open(tagged("https://$allowed/api")).execute().close()
        }
        assertEquals("拷贝直连不允许跳转至其他站点", error.message)
        assertEquals(listOf("https://$allowed/api"), client.requested)
    }

    @Test
    fun aRedirectInsideTheAllowListKeepsTheDirectRoute() {
        val target = CopyAppProtocol.COPY_API_HOSTS[1]
        val client = TerminalClient(302, "https://$target/api")
        client.open(tagged("https://$allowed/api")).execute().close()
        assertEquals(listOf("https://$allowed/api"), client.requested)
    }

    @Test
    fun aHostOutsideTheAllowListNeverReachesTheNetwork() {
        val client = TerminalClient(200, null)
        val error = assertThrows(IOException::class.java) {
            client.open(tagged("https://$foreign/watch")).execute().close()
        }
        assertEquals("拷贝直连请求范围无效", error.message)
        assertEquals(emptyList<String>(), client.requested)
    }

    @Test
    fun aClosedDirectNetworkFailsWithARecognisableError() {
        val client = TerminalClient(200, null, directRouteClosed = { true })
        val error = assertThrows(IOException::class.java) {
            client.open(tagged("https://$allowed/api")).execute().close()
        }
        assertEquals("拷贝直连网络已切换", error.message)
        assertEquals(emptyList<String>(), client.requested)
    }
}
