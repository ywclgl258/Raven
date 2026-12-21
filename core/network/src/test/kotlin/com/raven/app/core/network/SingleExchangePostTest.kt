package com.raven.app.core.network

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Mutations use only the loopback server. */
class SingleExchangePostTest {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .addNetworkInterceptor(SiteSingleExchangeGuard)
        .readTimeout(1, TimeUnit.SECONDS)
        .build()

    private fun buildSiteHttpRequest(request: SiteHttpRequest, url: String, sessions: InMemorySiteSessionStore): Request {
        var built: Request? = null
        NativeSiteExchange(request, url, sessions, false) { result, _, _, _ ->
            check(built == null)
            built = result
        }.enqueue()
        return requireNotNull(built)
    }

    private fun request(server: MockWebServer, method: SiteHttpMethod = SiteHttpMethod.POST): Request {
        val request = SiteHttpRequest(
            url = server.url("/action").toString(), siteId = SiteId.HANIME1,
            method = method, kind = SiteRequestKind.API,
            followRedirects = false, allowRetry = false, allowCache = false, authEpoch = 1L,
            body = "saved=true".encodeToByteArray(),
        )
        return buildSiteHttpRequest(request, request.url, InMemorySiteSessionStore())
    }

    @Test
    fun progressAndRemovalUseOneNetworkExchangeEvenWhenCloned() {
        MockWebServer().use { server ->
            server.start()
            listOf(SiteHttpMethod.PUT, SiteHttpMethod.DELETE).forEach { method ->
                server.enqueue(MockResponse().setResponseCode(204))
                val action = request(server, method)
                client.newCall(action).execute().use { assertEquals(204, it.code) }
                assertEquals(method.name, server.takeRequest().method)
                assertThrows(IOException::class.java) { client.newCall(action.newBuilder().build()).execute().close() }
            }
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun onlyHostScopedPostsReceiveTheStoredTokenEvenWithoutCookies() {
        val sessions = InMemorySiteSessionStore()
        val site = SiteId.MANGACOPY
        val api = CopyAppProtocol.COPY_API_HOSTS.first()
        sessions.saveBearerToken(site, "fixture")
        val provider = object : AuthProvider {
            override val mode = AuthMode.JwtBearer
            override fun decorateRequestHeaders(request: SiteHttpRequest, host: String) =
                CopyAppProtocol.accountHeaders(sessions, site, request.authEpoch, CopyAppProtocol.isPinnedApiHost(host), "changed")
        }
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(site, "Copy", primaryKind = MediaKind.SERIAL_COMIC, defaultHost = api)
            override val authProvider = provider
        }
        val registry = SiteRegistry(listOf(plugin))
        val transport = client.newBuilder()
            .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.API) { registry })
            .addInterceptor { chain ->
                val sent = chain.request()
                val scope = sent.tag(SiteRequestTag::class.java)?.siteRequest?.sessionScope
                assertEquals(if (scope == RequestSessionScope.SITE) "Token fixture" else null, sent.header("Authorization"))
                Response.Builder().request(sent).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("".toResponseBody()).build()
            }.build()
        RequestSessionScope.entries.forEach { scope ->
            val post = SiteHttpRequest(
                "https://$api/api/v3/member/comment", site, SiteHttpMethod.POST, SiteRequestKind.API,
                body = "comment=hello".encodeToByteArray(), sessionScope = scope, authEpoch = sessions.authEpoch(site),
                allowCookies = false, allowCache = false, allowRetry = false, followRedirects = false,
            )
            transport.newCall(buildSiteHttpRequest(post, post.url, sessions)).execute().close()
        }
    }

    @Test
    fun repeatingOneConfirmedCallCannotConsumeASecondResponse() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(MockResponse().setResponseCode(409))
            val call = client.newCall(request(server))
            call.execute().use { assertEquals(204, it.code) }
            assertThrows(IOException::class.java) { call.clone().execute().close() }
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun redirectsThrottlingAndRejectionNeverReplayTheBody() {
        MockWebServer().use { server ->
            server.start()
            val codes = listOf(307, 308, 401, 403, 429, 503)
            codes.forEachIndexed { index, code ->
                server.enqueue(MockResponse().setResponseCode(code).setHeader("Location", "/redirect")
                    .setHeader("Retry-After", "0"))
                client.newCall(request(server)).execute().use { assertEquals(code, it.code) }
                assertEquals(index + 1, server.requestCount)
                assertEquals("/action", server.takeRequest(1, TimeUnit.SECONDS)?.path)
            }
        }
    }

    @Test
    fun disconnectOrTimeoutAfterReceiptDoesNotResubmit() {
        for (failure in listOf(SocketPolicy.DISCONNECT_AFTER_REQUEST, SocketPolicy.NO_RESPONSE)) {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse().setSocketPolicy(failure))
                server.enqueue(MockResponse().setResponseCode(204))
                val request = request(server)
                assertThrows(IOException::class.java) { client.newCall(request).execute().close() }
                assertEquals(1, server.requestCount)
                assertEquals("saved=true", server.takeRequest(1, TimeUnit.SECONDS)?.body?.readUtf8())
            }
        }
    }
}
