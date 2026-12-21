package com.raven.app.core.network

import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.common.ResponseLimitExceeded
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteResponseCancellationTest {
    private val reading = CountDownLatch(1)
    private val idle = CountDownLatch(1)
    private val client = OkHttpClient.Builder()
        .eventListener(object : EventListener() {
            override fun responseBodyStart(call: Call) = reading.countDown()
        })
        .callTimeout(10, TimeUnit.SECONDS)
        .build().also { it.dispatcher.idleCallback = Runnable { idle.countDown() } }

    private suspend fun Call.receive(): SiteHttpResponse = suspendCancellableCoroutine {
        enqueueResponse(it, 1024 * 1024L, SiteHttpRequest(url = request().url.toString()))
    }

    @Test
    fun cancellingAnInProgressReadReleasesTheCallWithoutReplayingIt() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("x".repeat(128 * 1024)).throttleBody(1024, 100, TimeUnit.MILLISECONDS))
            val call = client.newCall(Request.Builder().url(server.url("/body")).build())
            val caller = launch(start = CoroutineStart.UNDISPATCHED) { call.receive() }
            try {
                assertTrue(reading.await(5, TimeUnit.SECONDS))
            } finally {
                caller.cancelAndJoin()
            }
            assertTrue(caller.isCancelled)
            assertTrue(call.isCanceled())
            assertTrue(idle.await(5, TimeUnit.SECONDS))
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun aPeerClosingMidBodyFailsAnActiveCallerAndDoesNotReplay() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("x".repeat(65536)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            val call = client.newCall(Request.Builder().url(server.url("/body")).build())
            assertThrows(IOException::class.java) { runBlocking { call.receive() } }
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun redirectDocumentDoesNotConsumeTheMediaProbeBudgetButPartialPayloadsStillDo() {
        val direct = client.newBuilder().followRedirects(false).build()
        MockWebServer().use { server ->
            val url = server.url("/probe")
            val policy = SiteHttpRequest(
                url = url.toString(), kind = SiteRequestKind.MEDIA, rangeHeader = "bytes=0-31",
                followRedirects = false, maxResponseBytes = 32L,
            )
            val request = Request.Builder().url(url).header("Range", "bytes=0-31").build()
            fun probe(code: Int, size: Int, options: SiteHttpRequest = policy): SiteHttpResponse = runBlocking {
                server.enqueue(MockResponse().setResponseCode(code).setHeader("Location", "/other").setBody("x".repeat(size)))
                suspendCancellableCoroutine { direct.newCall(request).enqueueResponse(it, 32, options) }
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
                val response = client.newCall(if (code == 200) builder.head().build() else builder.build()).receive()
                assertEquals(code, response.code)
                assertEquals(0, response.body.size)
            }
        }
    }
}
