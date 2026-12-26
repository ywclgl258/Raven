package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteParsedResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class VideoPublicPipelineTest {
    private class Pipeline(
        val handle: (SiteHttpRequest, Int, ByteArray, ByteArray) -> SiteParsedResponse,
    ) : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = error("Unexpected additional GET")

        override suspend fun fetchAndParse(
            request: SiteHttpRequest, parseOp: Int, bodyMode: Int, parsePrefix: ByteArray,
            parseSuffix: ByteArray, parseArgument: Long, parseLimit: Int, parseAscending: Boolean,
        ): SiteParsedResponse = handle(request, parseOp, parsePrefix, parseSuffix)
    }

    @Test
    fun hohojReadsBodylessFramesAndRetainsPagination() = runTest {
        assumeTrue(RustParsers.load())
        val http = Pipeline { request, operation, _, _ ->
            val frame = RustParsers.encodePacket {
                when (operation) {
                    170 -> { int(4); int(0) }
                    134 -> strings(listOf("/main_ctg?id=12&name=Samples"))
                    else -> error("Unexpected operation $operation")
                }
            }
            SiteParsedResponse(SiteHttpResponse(200, request.url), checkNotNull(frame))
        }
        val plugin = HohojSitePlugin(http)
        val page = plugin.feedSource.loadFeed(FeedRequest(siteId = SiteId.HOHOJ))
        assertEquals(4, page.totalPages)
        assertTrue(page.items.isEmpty())
        assertEquals("Samples", plugin.directorySource.loadDirectory("categories", 1, null).single().title)
    }

    @Test
    fun directoryUsesSegmentPrefixAndPreservesLoginResponseWhenParsingDeclines() = runTest {
        assumeTrue(RustParsers.load())
        val operations = mutableListOf<Int>()
        val http = Pipeline { request, operation, prefix, _ ->
            operations += operation
            val expected = RustParsers.encodePacket { text(if (operation == 144) "/tags/" else "") }
            assertTrue(prefix.contentEquals(expected))
            if (operation == 145) {
                val body = """<title>Login</title><input id="login_username">""".encodeToByteArray()
                SiteParsedResponse(SiteHttpResponse(200, request.url, body = body), null)
            } else {
                val frame = RustParsers.encodePacket {
                    text("/tags/sample/")
                    text("sample")
                    text("Sample")
                    text("")
                    text("")
                    long(12)
                    flag(false)
                }
                SiteParsedResponse(SiteHttpResponse(200, request.url), frame)
            }
        }
        val directory = R34vSitePlugin(http, InMemorySiteSessionStore()).directorySource
        assertEquals("Sample", directory.loadDirectory("tags", 1, null).single().title)
        val denied = runCatching { directory.loadDirectory("works", 1, null) }
        assertTrue(denied.exceptionOrNull() is SiteException.AuthRequired)
        assertEquals(listOf(144, 145), operations)
    }

    @Test
    fun declinedParserReturnsChallengeWithoutRepeatingRequest() = runTest {
        assumeTrue(RustParsers.load())
        var requests = 0
        val http = Pipeline { request, operation, _, suffix ->
            requests++
            assertEquals(192, operation)
            assertFalse(request.allowCookies)
            assertTrue(suffix.contentEquals(RustParsers.encodePacket { text("") }))
            val headers = mapOf("cf-mitigated" to listOf("challenge"))
            SiteParsedResponse(SiteHttpResponse(200, request.url, headers, "<html>Checking your browser</html>".encodeToByteArray()), null)
        }
        val plugin = LeakGallerySitePlugin(http)
        val result = runCatching { plugin.loadFeed(FeedRequest(siteId = plugin.id)) }
        assertTrue(result.exceptionOrNull() is SiteException.Forbidden)
        assertEquals(1, requests)
    }

    @Test
    fun hohojValidatesPlaybackRedirectBeforeDecodingFrame() = runTest {
        assumeTrue(RustParsers.load())
        val http = Pipeline { request, operation, _, _ ->
            assertEquals(197, operation)
            assertFalse(request.followRedirects)
            assertFalse(request.allowCookies)
            SiteParsedResponse(SiteHttpResponse(200, "https://other.invalid/video?id=123"), byteArrayOf())
        }
        val result = runCatching { HohojSitePlugin(http).videoSource.loadVideoDetail("/video?id=123") }
        assertTrue(result.exceptionOrNull() is SiteException.ParseError)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("地址与作品不匹配"))
    }
}
