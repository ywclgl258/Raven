package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoSiteHttpTest {
    private val url = "https://a.invalid/path"
    private val site = SiteId.MISSAV
    private val mirrors = HostRouter.Standard(listOf("a.invalid", "b.invalid"))

    @Test
    fun rateLimitKeepsSecondStatusAndWaitsAtMostOnce() = runTest {
        val http = FakeHttpClientAdapter {
            SiteHttpResponse(429, it.url, mapOf("Retry-After" to listOf("130")))
        }
        val error = runCatching { VideoSiteHttp.fetchHtmlWithMirror(http, mirrors, site, url) }.exceptionOrNull()
        assertTrue(error is SiteException.RateLimited)
        assertEquals(120_000L, testScheduler.currentTime)
        assertEquals(listOf(url, url), http.requests.map { it.url })
        if (RustParsers.available) {
            assertEquals(120_000L, VideoSiteHttp.nativeRetry(1, 130L, 0L))
            assertEquals(-1L, VideoSiteHttp.nativeRetry(2, 130L, 0L))
            assertEquals(35L, VideoSiteHttp.nativeRetry(1, null, 35L))
        }
    }

    @Test
    fun leaseComesFirstAndMirrorErrorsDoNotReplaceOriginalFailure() = runTest {
        val hosts = listOf("b.invalid", "", "a.invalid", "b.invalid")
        if (RustParsers.available) {
            assertEquals(listOf("b.invalid", "a.invalid"), VideoSiteHttp.nativeOrigins(hosts))
        }
        val router = object : HostRouter by mirrors {
            override suspend fun activeHost(routeKey: String) = "b.invalid"
        }
        val http = FakeHttpClientAdapter { SiteHttpResponse(if (it.url == url) 500 else 403, it.url) }
        val failure = runCatching { VideoSiteHttp.fetchHtmlWithMirror(http, router, site, url) }.exceptionOrNull()
        assertTrue(failure is SiteException.Forbidden)
        assertEquals(listOf("https://b.invalid/path", url), http.requests.map { it.url })
    }

    @Test
    fun accountOriginAndCancellationAreCheckedBeforeRetries() = runTest {
        val stale = FakeHttpClientAdapter { SiteHttpResponse(429, it.url, fromCache = true) }
        val failure = runCatching {
            VideoSiteHttp.fetchApiText(stale, site, url, allowCache = false, authEpoch = 17L)
        }.exceptionOrNull()
        assertTrue(failure is SiteException.ParseError)
        val request = stale.requests.single()
        assertEquals(SiteRequestKind.API, request.kind)
        assertEquals(17L, request.authEpoch)
        assertEquals(0L, testScheduler.currentTime)
        val cancelled = CancellationException("cancel")
        val http = FakeHttpClientAdapter { throw cancelled }
        assertSame(cancelled, runCatching { VideoSiteHttp.fetchHtmlWithMirror(http, mirrors, site, url) }.exceptionOrNull())
        assertEquals(1, http.requests.size)
    }
}
