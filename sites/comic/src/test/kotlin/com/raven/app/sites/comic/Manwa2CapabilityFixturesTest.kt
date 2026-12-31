package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5 base-capability fixtures for Manwa2: HTTP/API-code error mapping, detail/chapter/image
 * cache TTL and force reload, and host routing that rejects foreign redirects.
 */
class Manwa2CapabilityFixturesTest {
    private val base = "https://manwauu.cc"
    private val chapterUrl = "$base/comic/777/301"

    private fun constrainedPlugin(
        status: Int,
        headers: Map<String, List<String>> = emptyMap(),
        body: String = "",
    ): Manwa2SitePlugin {
        val http = FakeHttpClientAdapter()
        http.onUrlText("$base/cate?page=1", "<html></html>")
        http.onMatch({ it.url == "$base/api/cate" }) { req ->
            SiteHttpResponse(code = status, finalUrl = req.url, headers = headers, body = body.toByteArray())
        }
        return Manwa2SitePlugin(http)
    }

    private fun chapterPlugin(
        onImage: (String) -> SiteHttpResponse = { url ->
            FakeHttpClientAdapter.htmlResponse(
                url,
                """{"code":200,"data":{"images":[{"url":"https://tu.mwzu.cc/301/1.webp"}],"pagination":{"totalPages":1}}}""",
            )
        },
        clock: () -> Long = { 0L },
    ): Pair<Manwa2SitePlugin, FakeHttpClientAdapter> {
        val http = FakeHttpClientAdapter()
        http.onUrlText("$base/cate?page=1", "<html></html>")
        http.onUrlText(
            "$base/api/comic/777",
            """{"code":200,"data":{"title":"Demo","cover":"/c.jpg","author":"A","tags":"T"}}""",
        )
        http.onUrlText(
            "$base/api/comic/777/chapters",
            """{"code":200,"data":[{"id":301,"title":"Chapter 1","sortId":"1"}]}""",
        )
        http.onMatch({ it.url.startsWith("$base/api/comic/image/301?") }) { req -> onImage(req.url) }
        return Manwa2SitePlugin(http, clock) to http
    }

    @Test
    fun `manwa2 maps http statuses api codes and missing chapters to typed errors`() = runTest {
        val popular = FeedRequest(SiteId.MANWA2, section = "popular")

        val limited = constrainedPlugin(429, mapOf("Retry-After" to listOf("6")))
        val rateError = runCatching { limited.feedSource.loadFeed(popular) }.exceptionOrNull()
        assertTrue("expected RateLimited, got $rateError", rateError is SiteException.RateLimited)
        assertEquals(6L, (rateError as SiteException.RateLimited).retryAfterSeconds)

        assertTrue(
            runCatching { constrainedPlugin(401).feedSource.loadFeed(popular) }.exceptionOrNull()
                is SiteException.AuthRequired,
        )
        assertTrue(
            runCatching { constrainedPlugin(403).feedSource.loadFeed(popular) }.exceptionOrNull()
                is SiteException.Forbidden,
        )
        assertTrue(
            runCatching { constrainedPlugin(500).feedSource.loadFeed(popular) }.exceptionOrNull()
                is SiteException.Network,
        )

        val apiError = constrainedPlugin(200, body = """{"code":500,"msg":"boom"}""")
        assertTrue(
            runCatching { apiError.feedSource.loadFeed(popular) }.exceptionOrNull()
                is SiteException.ParseError,
        )

        val malformedSearch = Manwa2SitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/cate?page=1", "<html></html>")
            onMatch({ it.url.contains("/api/search") }) { req ->
                FakeHttpClientAdapter.htmlResponse(req.url, "not-json")
            }
        })
        assertTrue(
            runCatching { malformedSearch.searchSource.search(FeedRequest(SiteId.MANWA2, query = "x")) }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val (missing, _) = chapterPlugin(onImage = { url -> SiteHttpResponse(code = 404, finalUrl = url) })
        assertTrue(
            runCatching { missing.gallerySource.loadGalleryDetail(chapterUrl) }.exceptionOrNull()
                is SiteException.NotFound,
        )
    }

    @Test
    fun `manwa2 detail chapter and image caches honor ttl and force reload`() = runTest {
        var now = 1_000_000L
        val (plugin, http) = chapterPlugin(clock = { now })
        plugin.gallerySource.loadGalleryDetail(chapterUrl)
        plugin.gallerySource.loadGalleryDetail(chapterUrl)
        assertEquals(1, http.recordedRequests.count { it.url == "$base/api/comic/777" })
        assertEquals(1, http.recordedRequests.count { it.url == "$base/api/comic/777/chapters" })
        assertEquals(1, http.recordedRequests.count { it.url.startsWith("$base/api/comic/image/301?") })
        assertFalse(http.recordedRequests.first { it.url.startsWith("$base/api/comic/image/301?") }.allowCache)

        plugin.seriesSource.loadChapters("777")
        assertEquals(2, http.recordedRequests.count { it.url == "$base/api/comic/777/chapters" })

        now += Manwa2SitePlugin.DETAIL_CACHE_TTL_MS + 1
        plugin.gallerySource.loadGalleryDetail(chapterUrl)
        assertEquals(2, http.recordedRequests.count { it.url == "$base/api/comic/777" })
        assertEquals(1, http.recordedRequests.count { it.url.startsWith("$base/api/comic/image/301?") })

        now += Manwa2SitePlugin.CHAPTER_CACHE_TTL_MS + 1
        val detail = plugin.gallerySource.loadGalleryDetail(chapterUrl)
        assertEquals(2, http.recordedRequests.count { it.url.startsWith("$base/api/comic/image/301?") })

        plugin.gallerySource.loadGalleryPage(detail, 1, forceReload = true)
        assertEquals(3, http.recordedRequests.count { it.url.startsWith("$base/api/comic/image/301?") })
        assertFalse(http.recordedRequests.last().allowCache)
    }

    @Test
    fun `manwa2 link resolver and media hook normalize and reject invalid targets`() {
        val plugin = Manwa2SitePlugin(FakeHttpClientAdapter())
        val resolver = plugin.linkResolver
        assertTrue(resolver.canHandle("https://manwauu.cc/comic/777/301"))
        assertEquals(
            "https://manwauu.cc/comic/777/301",
            resolver.canonicalize("https://www.manwacx.cc/comic/777/301?foo=1"),
        )
        val gallery = resolver.resolve("https://manwauu.cc/comic/777/301#2") as ResolvedLink.Gallery
        assertEquals("777:301", gallery.id)
        assertEquals("https://manwauu.cc/comic/777/301", gallery.canonicalUrl)
        val chapters = resolver.resolve("https://manwauu.cc/comic/777#chapters") as ResolvedLink.Feed
        assertEquals("chapters", chapters.request.section)
        assertEquals("777", chapters.request.category)
        assertEquals("https://manwauu.cc/comic/777", resolver.canonicalize("https://www.manwacs.cc/comic/777"))
        assertFalse(resolver.canHandle("https://example.invalid/comic/777/301"))
        assertFalse(resolver.canHandle("https://tu.mwzu.cc/comic/777/301"))
        assertNull(resolver.resolve("https://manwauu.cc/"))
        assertNull(resolver.resolve("https://manwauu.cc/comic/image/301"))
        assertNull(resolver.canonicalize("https://example.invalid/comic/777/301"))

        assertEquals(
            "https://svip.mwtt.cc/media/x.jpg",
            plugin.rewriteImageHost("https://52.128.238.250:5367/media/x.jpg", 1),
        )
        assertEquals("https://mg.mwre.cc/a.jpg", plugin.rewriteImageHost("/a.jpg", 99))
        assertEquals("", plugin.rewriteImageHost("", 0))
        assertTrue(plugin.isEncryptedImageUrl("https://tu.mwzu.cc/301/1.webp"))
        assertFalse(plugin.isEncryptedImageUrl("https://example.invalid/301/1.webp"))
    }

    @Test
    fun `manwa2 host routing ignores foreign redirects and sends no auth headers`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText(
            "$base/cate?page=1",
            "<html></html>",
            finalUrl = "https://evil.example.com/cate?page=1",
        )
        val plugin = Manwa2SitePlugin(http)
        assertEquals("manwauu.cc", plugin.resolveActualHost())
        assertEquals("manwauu.cc", plugin.resolveActualHost())
        assertEquals(1, http.recordedRequests.count { it.url == "$base/cate?page=1" })
        assertFalse(plugin.descriptor.matchesHost("evil.example.com"))
        assertFalse(plugin.descriptor.matchesHost("manwauu.cc.evil.example.com"))
        val headers = plugin.apiHeaders("manwauu.cc")
        assertEquals(null, headers["Authorization"])
        assertEquals(null, headers["Cookie"])
    }

    @Test
    fun `manwa2 host routing accepts redirect to active mwli mirror`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText(
            "$base/cate?page=1",
            "<html></html>",
            finalUrl = "https://www.mwli.cc/cate?page=1",
        )
        val plugin = Manwa2SitePlugin(http)
        assertTrue(plugin.descriptor.matchesHost("www.mwli.cc"))
        assertEquals("www.mwli.cc", plugin.resolveActualHost())
    }
}
