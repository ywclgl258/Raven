package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * P5 base-capability fixtures for Hitomi: typed error mapping, cache TTL/forceReload,
 * failure non-caching, corrupt B-Tree index handling, input validation and link rejection.
 */
class HitomiCapabilityFixturesTest {
    private val cdn = HitomiSitePlugin.CDN_BASE

    private fun packBTreeNode(
        keys: List<ByteArray>,
        data: List<Pair<Long, Int>>,
        children: List<Long> = List(17) { 0L },
    ): ByteArray {
        val buf = ByteBuffer.allocate(HitomiSitePlugin.BTREE_NODE_BYTES).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(keys.size)
        for (k in keys) {
            buf.putInt(k.size)
            buf.put(k)
        }
        buf.putInt(data.size)
        for ((offset, len) in data) {
            buf.putLong(offset)
            buf.putInt(len)
        }
        for (child in children) buf.putLong(child)
        return buf.array()
    }

    @Test
    fun `hitomi maps 404 403 500 oversized payload and malformed gallery scripts to typed errors`() = runTest {
        val notFound = HitomiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$cdn/gg.js", sampleGgJs)
            onUrlText("$cdn/galleries/404.js", "", code = 404)
        })
        assertTrue(
            runCatching { notFound.gallerySource.loadGalleryDetail("https://hitomi.la/galleries/404.html") }
                .exceptionOrNull() is SiteException.NotFound,
        )

        val forbidden = HitomiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$cdn/gg.js", sampleGgJs)
            onUrlText("$cdn/galleries/403.js", "", code = 403)
        })
        assertTrue(
            runCatching { forbidden.gallerySource.loadGalleryDetail("https://hitomi.la/galleries/403.html") }
                .exceptionOrNull() is SiteException.Forbidden,
        )

        val serverError = HitomiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$cdn/gg.js", sampleGgJs)
            onUrlText("$cdn/galleries/500.js", "", code = 500)
        })
        assertTrue(
            runCatching { serverError.gallerySource.loadGalleryDetail("https://hitomi.la/galleries/500.html") }
                .exceptionOrNull() is SiteException.Network,
        )

        val malformed = HitomiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$cdn/gg.js", sampleGgJs)
            onUrlText("$cdn/galleries/123.js", "var nope = 1;")
        })
        assertTrue(
            runCatching { malformed.gallerySource.loadGalleryDetail("https://hitomi.la/galleries/123.html") }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val oversized = HitomiSitePlugin(FakeHttpClientAdapter().apply {
            onUrl("$cdn/index-all.nozomi", SiteHttpResponse(
                code = 206,
                finalUrl = "$cdn/index-all.nozomi",
                headers = mapOf("Content-Range" to listOf("bytes 0-48/1000")),
                body = ByteArray(HitomiSitePlugin.PAGE_BYTES + 1),
            ))
        })
        assertTrue(
            runCatching { oversized.feedSource.loadFeed(FeedRequest(SiteId.HITOMI, sort = FeedSort.NEWEST)) }
                .exceptionOrNull() is SiteException.ParseError,
        )
    }

    @Test
    fun `hitomi routing detail and search caches honor ttl and force reload`() = runTest {
        var now = 1_000_000L
        val http = FakeHttpClientAdapter()
        http.onUrlText("$cdn/gg.js", sampleGgJs)
        http.onUrlText("$cdn/galleries/123456.js", galleryJs(123456))
        http.onBinaryWithRange("$cdn/tag/female:sole%20female-all.nozomi", packBigEndianInts(listOf(222)))
        http.onBinaryWithRange("$cdn/index-all.nozomi", packBigEndianInts(listOf(123456, 222)))
        val plugin = HitomiSitePlugin(http) { now }

        val detailUrl = "https://hitomi.la/galleries/123456.html"
        assertEquals("123456", plugin.gallerySource.loadGalleryDetail(detailUrl).item.id)
        assertEquals(1, http.recordedRequests.count { it.url.endsWith("/gg.js") })
        assertEquals(1, http.recordedRequests.count { it.url.endsWith("/123456.js") })

        plugin.gallerySource.loadGalleryDetail(detailUrl)
        assertEquals(1, http.recordedRequests.count { it.url.endsWith("/gg.js") })
        assertEquals(1, http.recordedRequests.count { it.url.endsWith("/123456.js") })

        now += HitomiSitePlugin.GG_ROUTING_TTL_MS + 1
        plugin.gallerySource.loadGalleryDetail(detailUrl)
        assertEquals(2, http.recordedRequests.count { it.url.endsWith("/gg.js") })
        assertEquals(1, http.recordedRequests.count { it.url.endsWith("/123456.js") })

        plugin.gallerySource.resolvePageImage(
            "https://hitomi.la/reader/123456.html#1",
            preferOriginal = false,
            forceReload = true,
        )
        assertEquals(3, http.recordedRequests.count { it.url.endsWith("/gg.js") })
        assertEquals(2, http.recordedRequests.count { it.url.endsWith("/123456.js") })

        val searchRequest = FeedRequest(SiteId.HITOMI, query = "-female:sole_female")
        val first = plugin.searchSource.search(searchRequest)
        assertEquals(listOf("123456"), first.items.map { it.id })
        val tagRequests = http.recordedRequests.count { it.url.endsWith("/tag/female:sole%20female-all.nozomi") }
        assertEquals(1, tagRequests)

        plugin.searchSource.search(searchRequest)
        assertEquals(
            1,
            http.recordedRequests.count { it.url.endsWith("/tag/female:sole%20female-all.nozomi") },
        )

        now += HitomiSitePlugin.SEARCH_CACHE_TTL_MS + 1
        plugin.searchSource.search(searchRequest)
        assertEquals(
            2,
            http.recordedRequests.count { it.url.endsWith("/tag/female:sole%20female-all.nozomi") },
        )
    }

    @Test
    fun `hitomi failed routing gallery and search responses are not cached and recover on retry`() = runTest {
        var failRouting = true
        val routingHttp = FakeHttpClientAdapter()
        routingHttp.onMatch({ it.url.endsWith("/gg.js") }) { req ->
            if (failRouting) {
                SiteHttpResponse(code = 503, finalUrl = req.url)
            } else {
                FakeHttpClientAdapter.htmlResponse(req.url, sampleGgJs)
            }
        }
        routingHttp.onUrlText("$cdn/galleries/555.js", galleryJs(555))
        val routingPlugin = HitomiSitePlugin(routingHttp)
        assertTrue(
            runCatching { routingPlugin.gallerySource.loadGalleryDetail("https://hitomi.la/galleries/555.html") }
                .exceptionOrNull() is SiteException.Network,
        )
        failRouting = false
        assertEquals(
            "555",
            routingPlugin.gallerySource.loadGalleryDetail("https://hitomi.la/galleries/555.html").item.id,
        )
        assertEquals(2, routingHttp.recordedRequests.count { it.url.endsWith("/gg.js") })

        var badGallery = true
        val galleryHttp = FakeHttpClientAdapter()
        galleryHttp.onUrlText("$cdn/gg.js", sampleGgJs)
        galleryHttp.onMatch({ it.url.endsWith("/galleries/555.js") }) { req ->
            val body = if (badGallery) "var nope = 1;" else galleryJs(555)
            FakeHttpClientAdapter.htmlResponse(req.url, body)
        }
        val galleryPlugin = HitomiSitePlugin(galleryHttp)
        assertTrue(
            runCatching { galleryPlugin.gallerySource.loadGalleryDetail("https://hitomi.la/galleries/555.html") }
                .exceptionOrNull() is SiteException.ParseError,
        )
        badGallery = false
        assertEquals(
            "555",
            galleryPlugin.gallerySource.loadGalleryDetail("https://hitomi.la/galleries/555.html").item.id,
        )
        assertEquals(2, galleryHttp.recordedRequests.count { it.url.endsWith("/galleries/555.js") })

        var failTag = true
        val searchHttp = FakeHttpClientAdapter()
        searchHttp.onMatch({ it.url.endsWith("/tag/female:sole%20female-all.nozomi") }) { req ->
            if (failTag) {
                SiteHttpResponse(
                    code = 429,
                    finalUrl = req.url,
                    headers = mapOf("Retry-After" to listOf("4")),
                )
            } else {
                SiteHttpResponse(code = 200, finalUrl = req.url, body = packBigEndianInts(listOf(222)))
            }
        }
        searchHttp.onBinaryWithRange("$cdn/index-all.nozomi", packBigEndianInts(listOf(123456, 222)))
        searchHttp.onUrlText("$cdn/gg.js", sampleGgJs)
        searchHttp.onUrlText("$cdn/galleries/123456.js", galleryJs(123456))
        val searchPlugin = HitomiSitePlugin(searchHttp)
        val searchRequest = FeedRequest(SiteId.HITOMI, query = "-female:sole_female")
        val error = runCatching { searchPlugin.searchSource.search(searchRequest) }.exceptionOrNull()
        assertTrue("expected RateLimited, got $error", error is SiteException.RateLimited)
        assertEquals(4L, (error as SiteException.RateLimited).retryAfterSeconds)
        failTag = false
        assertEquals(listOf("123456"), searchPlugin.searchSource.search(searchRequest).items.map { it.id })
        assertEquals(
            2,
            searchHttp.recordedRequests.count { it.url.endsWith("/tag/female:sole%20female-all.nozomi") },
        )
    }

    @Test
    fun `hitomi rejects invalid index versions corrupt word data and btree cycles`() = runTest {
        val badVersion = HitomiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$cdn/galleriesindex/version", "not-a-version")
        })
        assertTrue(
            runCatching {
                badVersion.searchSource.search(FeedRequest(SiteId.HITOMI, query = "cat"))
            }.exceptionOrNull() is SiteException.ParseError,
        )

        val version = "1740000123"
        val catKey = HitomiSitePlugin.sha256Prefix4("cat")
        val corruptData = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putInt(5).putInt(1).array()
        val corruptNode = packBTreeNode(keys = listOf(catKey), data = listOf(0L to 8))
        val corrupt = HitomiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$cdn/galleriesindex/version", version)
            onBinaryWithRange("$cdn/galleriesindex/galleries.$version.index", corruptNode)
            onBinaryWithRange("$cdn/galleriesindex/galleries.$version.data", corruptData)
        })
        assertTrue(
            runCatching {
                corrupt.searchSource.search(FeedRequest(SiteId.HITOMI, query = "cat"))
            }.exceptionOrNull() is SiteException.ParseError,
        )

        val maxKey = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val loopChildren = MutableList(17) { 0L }.apply { this[0] = HitomiSitePlugin.BTREE_NODE_BYTES.toLong() }
        val loopNode = packBTreeNode(keys = listOf(maxKey), data = listOf(0L to 0), children = loopChildren)
        val cyclic = HitomiSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$cdn/galleriesindex/version", version)
            onBinaryWithRange("$cdn/galleriesindex/galleries.$version.index", loopNode + loopNode)
        })
        assertTrue(
            runCatching {
                cyclic.searchSource.search(FeedRequest(SiteId.HITOMI, query = "cat"))
            }.exceptionOrNull() is SiteException.ParseError,
        )
    }

    @Test
    fun `hitomi validates feed page bounds and rejects malformed gallery urls and links`() = runTest {
        val plugin = HitomiSitePlugin(FakeHttpClientAdapter())
        assertTrue(
            runCatching { plugin.feedSource.loadFeed(FeedRequest(SiteId.HITOMI, page = 0)) }
                .exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching {
                plugin.feedSource.loadFeed(FeedRequest(SiteId.HITOMI, page = HitomiSitePlugin.MAX_PAGE + 1))
            }.exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching {
                plugin.gallerySource.loadGalleryDetail("https://hitomi.la/galleries/not-a-number.html")
            }.exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching {
                plugin.gallerySource.loadGalleryDetail("https://example.invalid/galleries/123.html")
            }.exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching {
                plugin.gallerySource.resolvePageImage(
                    "https://hitomi.la/reader/123456.html#0",
                    preferOriginal = false,
                    forceReload = false,
                )
            }.exceptionOrNull() is SiteException.ParseError,
        )

        val resolver = plugin.linkResolver
        assertFalse(resolver.canHandle("https://example.invalid/galleries/123.html"))
        assertNull(resolver.resolve("https://example.invalid/galleries/123.html"))
        assertNull(resolver.resolve("https://hitomi.la/galleries/abc.html"))
        assertNull(resolver.resolve("https://hitomi.la/reader/123456.html#0"))
        assertNull(resolver.resolve("https://hitomi.la/unknown-page.html"))
        assertNull(resolver.canonicalize("https://example.invalid/galleries/123.html"))
    }
}
