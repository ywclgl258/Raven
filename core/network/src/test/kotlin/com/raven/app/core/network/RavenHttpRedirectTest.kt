package com.raven.app.core.network

import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import java.io.IOException
import okhttp3.Headers
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RavenHttpRedirectTest {
    @get:Rule val temp = TemporaryFolder()
    private val origin = "https://origin.example/item"
    private val cdn = "https://media.example/file"
    private val request = Request.Builder().url(origin).build()

    private class Hops(
        media: MediaRedirectCache? = null,
        cache: RavenHttpCache? = null,
        single: Boolean = false,
        image: Boolean = false,
        follow: Boolean = true,
        followSsl: Boolean = true,
        val reply: (Int, Request) -> Pair<Int, String?>,
    ) : RavenHttpClient(
        mediaRedirectCache = media, cache = cache, singleExchangeGuard = single,
        imageRedirectGuard = image, followRedirects = follow, followSslRedirects = followSsl,
    ) {
        val calls = mutableListOf<Request>()
        val payloads = mutableListOf<String>()

        override fun dispatchSingleHop(
            call: RavenHttpCall,
            request: Request,
            body: ByteArray,
            readMs: Int,
            deadlineNanos: Long?,
            allowRedirects: Boolean,
        ): Response {
            calls.add(request)
            payloads.add(body.decodeToString())
            val (status, location) = reply(calls.size, request)
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture")
                .apply { location?.let { header("Location", it) } }
                .body("response".toResponseBody()).build()
        }
    }

    @Test fun redirectsPreserveOnlyTheExpectedMethodAndBodyAndStripCrossHostCredentials() {
        val post = request.newBuilder().post("item".toRequestBody())
            .header("Content-Type", "text/plain")
            .header("Authorization", "test").header("Cookie", "test=1").build()
        for (status in listOf(300, 301, 302, 303, 307, 308)) {
            val client = Hops { hop, _ -> if (hop == 1) status to cdn else 200 to null }
            client.open(post).execute().use { assertEquals(200, it.code) }
            assertEquals(2, client.calls.size)
            val next = client.calls.last()
            val preserve = status == 307 || status == 308
            assertEquals(if (preserve) "POST" else "GET", next.method)
            assertEquals(if (preserve) "item" else "", client.payloads.last())
            if (!preserve) assertNull(next.header("Content-Type"))
            assertNull(next.header("Authorization"))
            assertNull(next.header("Cookie"))
        }
    }

    @Test fun redirectLoopStopsBeforeDispatchingHopTwentyTwo() {
        val client = Hops { _, _ -> 302 to "/loop" }
        val error = assertThrows(IOException::class.java) { client.open(request).execute() }
        assertTrue(error.message.orEmpty().contains("Too many follow-up requests"))
        assertEquals(21, client.calls.size)
    }

    @Test fun redirectGuardsTerminateWithoutReplayingTheRequest() {
        val plain = "http://origin.example/item"
        for (client in listOf(
            Hops(single = true) { _, _ -> 307 to cdn },
            Hops(follow = false) { _, _ -> 307 to cdn },
            Hops(followSsl = false) { _, _ -> 307 to plain },
            Hops { _, _ -> 307 to null },
            Hops { _, _ -> 307 to "https://[" },
        )) {
            client.open(request).execute().use { assertEquals(307, it.code) }
            assertEquals(1, client.calls.size)
        }
        val client = Hops { _, _ -> 302 to plain }
        assertThrows(IOException::class.java) { client.open(request).execute() }
        val image = Hops(image = true, single = true) { _, _ -> 302 to plain }
        assertThrows(IOException::class.java) { image.open(request).execute() }
        val tagged = request.newBuilder().tag(NoImageRedirects::class.java, NoImageRedirects).build()
        val noImage = Hops(image = true) { _, _ -> 302 to null }
        assertThrows(IOException::class.java) { noImage.open(tagged).execute() }
        assertEquals(listOf(1, 1, 1), listOf(client, image, noImage).map { it.calls.size })
    }

    @Test fun staleMediaRedirectRefreshesOnceAndKeepsTheReplacement() {
        val media = MediaRedirectCache(eligible = { true })
        val client = Hops(media) { hop, _ ->
            when (hop) {
                1 -> 302 to cdn
                3 -> 403 to null
                4 -> 302 to "$cdn-new"
                else -> 200 to null
            }
        }
        repeat(3) { client.open(request).execute().use { assertEquals(200, it.code) } }
        assertEquals(listOf(origin, cdn, cdn, origin, "$cdn-new", "$cdn-new"), client.calls.map { it.url.toString() })
        assertEquals("$cdn-new", media.getCachedRedirect(origin)?.toString())
    }

    @Test fun isolatedDisabledAndWriteRequestsDoNotLookUpMediaTargets() {
        val media = MediaRedirectCache(eligible = { throw AssertionError("Unexpected eligibility check") })
        val client = Hops(media) { _, _ -> 200 to null }
        for (policy in listOf(
            SiteHttpRequest(origin, followRedirects = false),
            SiteHttpRequest(origin, sessionScope = RequestSessionScope.ISOLATED),
        )) {
            val tagged = request.newBuilder().tag(SiteRequestTag::class.java, SiteRequestTag(siteRequest = policy)).build()
            client.open(tagged).execute().close()
        }
        client.open(request.newBuilder().post("item".toRequestBody()).build()).execute().close()
        assertEquals(3, client.calls.size)
        assertEquals(MediaRedirectCache.LookupStats(0, 0), media.lookupStats())
    }

    @Test fun conditionalAndCacheOnlyReadsRespectTheCachedBodyAndNetworkBudget() {
        val cache = RavenHttpCache(temp.newFolder(), 1L shl 20)
        val headers = Headers.Builder().add("ETag", "v1").add("Cache-Control", "max-age=0").build()
        cache.put(request, 200, Protocol.HTTP_1_1, headers, 1, 2, "cached".encodeToByteArray())
        val client = Hops(cache = cache) { _, sent ->
            assertEquals("v1", sent.header("If-None-Match"))
            304 to null
        }
        fun cacheOnly(url: String) = request.newBuilder().url(url).header("Cache-Control", "only-if-cached").build()
        client.open(cacheOnly(origin)).execute().use { assertEquals("cached", it.body.string()) }
        client.open(cacheOnly(cdn)).execute().use { assertEquals(504, it.code) }
        assertTrue(client.calls.isEmpty())
        client.open(request).execute().use {
            assertEquals(200, it.code)
            assertEquals("cached", it.body.string())
        }
        assertEquals(1, client.calls.size)
    }
}
