package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5 base-capability fixtures for nhentai: typed error mapping, response-cache TTL and
 * failure non-caching, CDN rotation cap, page bounds and link rejection.
 */
class NhentaiCapabilityFixturesTest {
    private val base = "https://nhentai.net"
    private val cdnJson = """{"image_servers":["https://i1.nhentai.net/","https://i2.nhentai.net/"],"thumb_servers":["https://t1.nhentai.net/"]}"""

    private fun summaryJson(id: Int, mediaId: Int, title: String): String =
        """{"id":$id,"media_id":"$mediaId","english_title":"$title","japanese_title":"別名 $id",
           "thumbnail":{"path":"galleries/$mediaId/thumb.webp","width":350,"height":500},
           "num_pages":3,"num_favorites":10}""".trimIndent()

    private fun detailJson(id: Int = 550001, mediaId: Int = 990001): String = """
        {
          "id": $id,
          "media_id": "$mediaId",
          "title": { "english": "[ArtistA] Sample Book", "japanese": "[作家A] サンプル本" },
          "thumbnail": { "path": "galleries/$mediaId/cover.jpg.jpg", "width": 350, "height": 495 },
          "num_pages": 3,
          "num_favorites": 888,
          "tags": [ { "type": "language", "name": "chinese", "count": 10 } ],
          "pages": [
            { "number": 1, "path": "galleries/$mediaId/1.webp.webp", "width": 1280, "height": 1800 },
            { "number": 2, "path": "galleries/$mediaId/2.png", "width": 1280, "height": 1800 },
            { "number": 3, "path": "galleries/$mediaId/3.jpg", "width": 1280, "height": 1800 }
          ]
        }
    """.trimIndent()

    @Test
    fun `nhentai maps 404 500 malformed json and unauthorized comments to typed errors`() = runTest {
        val feedMissing = NhentaiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/api/v2/galleries?page=1", "", code = 404)
        })
        assertTrue(
            runCatching { feedMissing.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, page = 1)) }
                .exceptionOrNull() is SiteException.NotFound,
        )

        val feedError = NhentaiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/api/v2/galleries?page=1", "", code = 500)
        })
        assertTrue(
            runCatching { feedError.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, page = 1)) }
                .exceptionOrNull() is SiteException.Network,
        )

        val feedMalformed = NhentaiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/api/v2/galleries?page=1", "{")
        })
        assertTrue(
            runCatching { feedMalformed.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, page = 1)) }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val searchMalformed = NhentaiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/api/v2/cdn", cdnJson)
            onMatch({ it.url.contains("/api/v2/search") }) { req ->
                FakeHttpClientAdapter.htmlResponse(req.url, "{")
            }
        })
        assertTrue(
            runCatching {
                searchMalformed.searchSource.search(FeedRequest(SiteId.NHENTAI, query = "elf"))
            }.exceptionOrNull() is SiteException.ParseError,
        )

        val detailMissing = NhentaiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/api/v2/cdn", cdnJson)
            onUrlText("$base/api/v2/galleries/550001", "", code = 404)
            onMatch({ it.url.endsWith("/related") }) { req -> FakeHttpClientAdapter.htmlResponse(req.url, "[]") }
        })
        assertTrue(
            runCatching { detailMissing.gallerySource.loadGalleryDetail("$base/g/550001/") }
                .exceptionOrNull() is SiteException.NotFound,
        )

        val detailError = NhentaiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/api/v2/cdn", cdnJson)
            onUrlText("$base/api/v2/galleries/550001", "", code = 500)
            onMatch({ it.url.endsWith("/related") }) { req -> FakeHttpClientAdapter.htmlResponse(req.url, "[]") }
        })
        assertTrue(
            runCatching { detailError.gallerySource.loadGalleryDetail("$base/g/550001/") }
                .exceptionOrNull() is SiteException.Network,
        )

        val detailMalformed = NhentaiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/api/v2/cdn", cdnJson)
            onUrlText("$base/api/v2/galleries/550001", "{")
            onMatch({ it.url.endsWith("/related") }) { req -> FakeHttpClientAdapter.htmlResponse(req.url, "[]") }
        })
        assertTrue(
            runCatching { detailMalformed.gallerySource.loadGalleryDetail("$base/g/550001/") }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val commentsMalformed = NhentaiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/api/v2/galleries/456/comments?page=1", "{")
        })
        assertTrue(
            runCatching { commentsMalformed.commentSource.loadComments("$base/g/456/", 0) }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val commentsUnauthorized = NhentaiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/api/v2/galleries/456/comments?page=1", "unauthorized", code = 401)
        })
        assertTrue(
            runCatching { commentsUnauthorized.commentSource.loadComments("$base/g/456/", 0) }
                .exceptionOrNull() is SiteException.AuthRequired,
        )
    }

    @Test
    fun `nhentai detail and search response caches honor ttl and failed responses are not cached`() = runTest {
        var now = 1_000_000L
        val http = FakeHttpClientAdapter()
        http.onUrlText("$base/api/v2/cdn", cdnJson)
        http.onUrlText("$base/api/v2/galleries/550001", detailJson())
        http.onMatch({ it.url.endsWith("/related") }) { req -> FakeHttpClientAdapter.htmlResponse(req.url, "[]") }
        http.onMatch({ it.url.contains("/api/v2/search") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, """{"num_pages":1,"result":[${summaryJson(7002, 9002, "Search Book")}]}""")
        }
        val plugin = NhentaiSitePlugin(http, clockMs = { now })
        val detailUrl = "$base/g/550001/"
        plugin.gallerySource.loadGalleryDetail(detailUrl)
        plugin.gallerySource.loadGalleryDetail(detailUrl)
        assertEquals(1, http.recordedRequests.count { it.url == "$base/api/v2/galleries/550001" })
        now += NhentaiSitePlugin.API_RESPONSE_CACHE_TTL_MS + 1
        plugin.gallerySource.loadGalleryDetail(detailUrl)
        assertEquals(2, http.recordedRequests.count { it.url == "$base/api/v2/galleries/550001" })

        val searchRequest = FeedRequest(SiteId.NHENTAI, query = "elf")
        plugin.searchSource.search(searchRequest)
        plugin.searchSource.search(searchRequest)
        assertEquals(1, http.recordedRequests.count { it.url.contains("/api/v2/search") })
        now += NhentaiSitePlugin.API_RESPONSE_CACHE_TTL_MS + 1
        plugin.searchSource.search(searchRequest)
        assertEquals(2, http.recordedRequests.count { it.url.contains("/api/v2/search") })

        var failSearch = true
        val failing = FakeHttpClientAdapter()
        failing.onUrlText("$base/api/v2/cdn", cdnJson)
        failing.onMatch({ it.url.contains("/api/v2/search") }) { req ->
            if (failSearch) {
                SiteHttpResponse(
                    code = 429,
                    finalUrl = req.url,
                    headers = mapOf("Retry-After" to listOf("5")),
                )
            } else {
                FakeHttpClientAdapter.htmlResponse(
                    req.url,
                    """{"num_pages":1,"result":[${summaryJson(7002, 9002, "Search Book")}]}""",
                )
            }
        }
        val failingPlugin = NhentaiSitePlugin(failing)
        val error = runCatching { failingPlugin.searchSource.search(searchRequest) }.exceptionOrNull()
        assertTrue("expected RateLimited, got $error", error is SiteException.RateLimited)
        assertEquals(5L, (error as SiteException.RateLimited).retryAfterSeconds)
        failSearch = false
        assertEquals("7002", failingPlugin.searchSource.search(searchRequest).items.single().id)
        assertEquals(2, failing.recordedRequests.count { it.url.contains("/api/v2/search") })
    }

    @Test
    fun `nhentai cdn reload rotates at most three times and skips terminal errors`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("$base/api/v2/cdn", cdnJson)
        http.onUrlText("$base/api/v2/galleries/550001", detailJson())
        http.onMatch({ it.url.endsWith("/related") }) { req -> FakeHttpClientAdapter.htmlResponse(req.url, "[]") }
        val plugin = NhentaiSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail("$base/g/550001/")
        var page = detail.pages[0]
        val firstUrl = plugin.gallerySource.reloadUrlOnError(
            SiteException.Network("cdn timeout", siteId = SiteId.NHENTAI),
            page,
        )
        assertNotNull(firstUrl)
        assertTrue(firstUrl!!.contains("cdn=1"))
        assertTrue(firstUrl.contains("reload=1"))

        var nextUrl: String? = firstUrl
        repeat(2) {
            page = plugin.gallerySource.resolvePageImage(requireNotNull(nextUrl), forceReload = true)
            nextUrl = plugin.gallerySource.reloadUrlOnError(
                SiteException.Network("cdn timeout", siteId = SiteId.NHENTAI),
                page,
            )
            assertNotNull(nextUrl)
        }
        page = plugin.gallerySource.resolvePageImage(requireNotNull(nextUrl), forceReload = true)
        assertNull(
            plugin.gallerySource.reloadUrlOnError(
                SiteException.Network("cdn timeout", siteId = SiteId.NHENTAI),
                page,
            ),
        )

        val basePage = detail.pages[0]
        assertNull(
            plugin.gallerySource.reloadUrlOnError(
                SiteException.NotFound("missing", siteId = SiteId.NHENTAI),
                basePage,
            ),
        )
        assertNull(
            plugin.gallerySource.reloadUrlOnError(
                SiteException.AuthRequired("login", siteId = SiteId.NHENTAI),
                basePage,
            ),
        )
        assertNull(
            plugin.gallerySource.reloadUrlOnError(
                SiteException.Forbidden(isChallenge = true, siteId = SiteId.NHENTAI),
                basePage,
            ),
        )
        assertNotNull(
            plugin.gallerySource.reloadUrlOnError(
                SiteException.Forbidden(isChallenge = false, siteId = SiteId.NHENTAI),
                basePage,
            ),
        )
    }

    @Test
    fun `nhentai page bounds and link resolver reject malformed and foreign targets`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("$base/api/v2/cdn", cdnJson)
        http.onUrlText("$base/api/v2/galleries/550001", detailJson())
        http.onMatch({ it.url.endsWith("/related") }) { req -> FakeHttpClientAdapter.htmlResponse(req.url, "[]") }
        val plugin = NhentaiSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail("$base/g/550001/")
        assertTrue(
            runCatching { plugin.gallerySource.loadGalleryPage(detail, 0) }
                .exceptionOrNull() is SiteException.NotFound,
        )
        assertTrue(
            runCatching { plugin.gallerySource.loadGalleryPage(detail, detail.pageCount + 1) }
                .exceptionOrNull() is SiteException.NotFound,
        )
        assertTrue(
            runCatching {
                plugin.gallerySource.resolvePageImage("$base/g/abc/", preferOriginal = false, forceReload = false)
            }.exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching {
                plugin.gallerySource.resolvePageImage("$base/g/123/0/", preferOriginal = false, forceReload = false)
            }.exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching {
                plugin.gallerySource.resolvePageImage(
                    "https://example.invalid/g/123/1/",
                    preferOriginal = false,
                    forceReload = false,
                )
            }.exceptionOrNull() is SiteException.ParseError,
        )

        val resolver = plugin.linkResolver
        assertFalse(resolver.canHandle("https://example.invalid/g/123/"))
        assertNull(resolver.resolve("https://example.invalid/g/123/"))
        assertNull(resolver.resolve("$base/g/abc/"))
        assertNull(resolver.resolve("$base/g/123/0/"))
        assertNull(resolver.resolve("$base/unknown/"))
        assertNull(resolver.canonicalize("https://example.invalid/g/123/"))
        assertNull(resolver.canonicalize("$base/g/123/0/"))
    }
}
