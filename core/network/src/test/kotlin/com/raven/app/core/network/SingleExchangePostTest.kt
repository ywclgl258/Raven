package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Local transport contract. No live account endpoint is known or enabled. */
class SingleExchangePostTest {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .addNetworkInterceptor(SiteSingleExchangeGuard)
        .readTimeout(1, TimeUnit.SECONDS)
        .build()

    private fun request(server: MockWebServer): Request {
        val request = SiteHttpRequest(
            url = server.url("/action").toString(), siteId = SiteId.HANIME1,
            method = SiteHttpMethod.POST, kind = SiteRequestKind.API,
            followRedirects = false, allowRetry = false, allowCache = false, authEpoch = 1L,
            body = "saved=true".encodeToByteArray(),
        )
        return buildSiteHttpRequest(request, request.url, InMemorySiteSessionStore())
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
