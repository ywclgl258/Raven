package com.raven.app.core.network

import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteResponseCancellationTest {
    private val reading = CountDownLatch(1)
    private val client: RavenHttpClient = object : RavenHttpClient(callTimeoutMillis = 10_000) {
        override fun dispatchSingleHop(
            call: RavenHttpCall,
            request: Request,
            body: ByteArray,
            readMs: Int,
            deadlineNanos: Long?,
            allowRedirects: Boolean,
        ): Response = super.dispatchSingleHop(call, request, body, readMs, deadlineNanos, allowRedirects)
            .also { reading.countDown() }
    }

    private suspend fun RavenHttpCall.receive(): SiteHttpResponse = suspendCancellableCoroutine {
        enqueueResponse(it, 1024 * 1024L, SiteHttpRequest(url = originalRequest.url.toString()))
    }

    @Test
    fun cancellingAnInProgressReadReleasesTheCallWithoutReplayingIt() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("x".repeat(128 * 1024)).throttleBody(1024, 100, TimeUnit.MILLISECONDS))
            val call = client.open(Request.Builder().url(server.url("/body")).build())
            val caller = launch(start = CoroutineStart.UNDISPATCHED) { call.receive() }
            try {
                assertTrue(reading.await(5, TimeUnit.SECONDS))
            } finally {
                caller.cancelAndJoin()
            }
            assertTrue(caller.isCancelled)
            assertTrue(call.isCanceled())
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun aPeerClosingMidBodyFailsAnActiveCallerAndDoesNotReplay() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("x".repeat(65536)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            val call = client.open(Request.Builder().url(server.url("/body")).build())
            assertThrows(IOException::class.java) { runBlocking { call.receive() } }
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun redirectDocumentDoesNotConsumeTheMediaProbeBudgetButPartialPayloadsStillDo() {
        val direct = client.copy(followRedirects = false)
        MockWebServer().use { server ->
            val url = server.url("/probe")
            val policy = SiteHttpRequest(
                url = url.toString(), kind = SiteRequestKind.MEDIA, rangeHeader = "bytes=0-31",
                followRedirects = false, maxResponseBytes = 32L,
            )
            val request = Request.Builder().url(url).header("Range", "bytes=0-31").build()
            fun probe(code: Int, size: Int, options: SiteHttpRequest = policy): SiteHttpResponse = runBlocking {
                server.enqueue(MockResponse().setResponseCode(code).setHeader("Location", "/other").setBody("x".repeat(size)))
                suspendCancellableCoroutine { direct.open(request).enqueueResponse(it, 32, options) }
            }
            for (code in listOf(300, 301, 302, 303, 307, 308)) {
                val response = probe(code, 4096)
                assertEquals(code, response.code)
                assertEquals("/other", response.header("Location"))
                assertEquals(0, response.body.size)
            }
            assertEquals(32, probe(206, 32).body.size)
            assertThrows(ResponseLimitExceeded::class.java) { probe(206, 33) }
            assertThrows(ResponseLimitExceeded::class.java) { probe(200, 33) }
            assertThrows(ResponseLimitExceeded::class.java) { probe(302, 33, policy.copy(rangeHeader = null)) }
            assertThrows(ResponseLimitExceeded::class.java) { probe(302, 33, policy.copy(kind = SiteRequestKind.API)) }
            assertEquals(11, server.requestCount)
        }
    }

    @Test
    fun headersOnBodylessResponsesDoNotAllocateOrReadTheAdvertisedResource() = runBlocking {
        MockWebServer().use { server ->
            for (code in listOf(200, 304)) {
                server.enqueue(MockResponse().setResponseCode(code).setHeader("Content-Length", "99999999"))
                val builder = Request.Builder().url(server.url("/metadata"))
                val response = client.open(if (code == 200) builder.head().build() else builder.build()).receive()
                assertEquals(code, response.code)
                assertEquals(0, response.body.size)
            }
        }
    }
}
