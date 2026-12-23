package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5 base-capability fixtures for XXCosplay: typed error mapping, gallery LRU/HTTP cache
 * flags, search/directory missing-page handling and video-detail validation.
 */
class XxCosplayCapabilityFixturesTest {
    private val origin = "https://xxcosplay.com"
    private val album = "$origin/albums/forest-light"
    private val media = "https://media.xxcosplay.com/Fixture%20Set"
    private val firstImage = "$media/0001.webp"
    private val secondImage = "$media/0002.webp"

    private val detail = """
        <html><head><meta property="og:image" content="$firstImage"></head><body>
        <main><article>
          <header><h1>Forest &amp; Light</h1>
            <p><a href="/artists/luna">Luna</a></p><div><a href="/tags/forest">Forest</a></div>
          </header>
          <div data-controller="lightbox">
            <div><a href="$firstImage" data-src="$firstImage"><img src="$firstImage" width="600" height="800"></a></div>
            <div><video playsinline poster="$media/poster.webp"><source src="$media/clip.mp4"></video></div>
            <div><a href="$secondImage" data-src="$secondImage"><img src="$secondImage"></a></div>
          </div>
          <footer><div data-controller="truncate">A fictional forest portrait session.</div></footer>
        </article></main></body></html>
    """.trimIndent()

    private val listing = """
        <main><h1>Sample albums</h1><div class="columns-1">
          <a class="break-inside-avoid" href="/albums/forest-light">
            <div class="skeleton"><img src="$firstImage" width="600" height="800"></div>
            <div><span aria-label="2 images">2</span><span aria-label="1 videos">1</span></div>
            <div><p>Luna</p><h3>Forest &amp; Light</h3></div>
          </a>
        </div></main>
    """.trimIndent()

    @Test
    fun `xxcosplay maps 429 401 403 500 and foreign redirects to typed errors`() = runTest {
        val limited = XxCosplaySitePlugin(FakeHttpClientAdapter().apply {
            stubDynamic("$origin/") { req ->
                SiteHttpResponse(
                    code = 429,
                    finalUrl = req.url,
                    headers = mapOf("Retry-After" to listOf("7")),
                )
            }
        })
        val rateError = runCatching { limited.feedSource.loadHome() }.exceptionOrNull()
        assertTrue("expected RateLimited, got $rateError", rateError is SiteException.RateLimited)
        assertEquals(7L, (rateError as SiteException.RateLimited).retryAfterSeconds)

        val unauthorized = XxCosplaySitePlugin(FakeHttpClientAdapter().apply {
            stubHtml("$origin/", "", code = 401)
        })
        assertTrue(
            runCatching { unauthorized.feedSource.loadHome() }.exceptionOrNull() is SiteException.AuthRequired,
        )

        val forbidden = XxCosplaySitePlugin(FakeHttpClientAdapter().apply {
            stubHtml("$origin/", "plain forbidden", code = 403)
        })
        val forbiddenError = runCatching { forbidden.feedSource.loadHome() }.exceptionOrNull()
        assertTrue(forbiddenError is SiteException.Forbidden)
        assertFalse((forbiddenError as SiteException.Forbidden).isChallenge)

        val serverError = XxCosplaySitePlugin(FakeHttpClientAdapter().apply {
            stubHtml("$origin/", "", code = 500)
        })
        assertTrue(
            runCatching { serverError.feedSource.loadHome() }.exceptionOrNull() is SiteException.Network,
        )

        val foreignRedirect = XxCosplaySitePlugin(FakeHttpClientAdapter().apply {
            stubHtml("$origin/", listing, finalUrl = "https://example.invalid/")
        })
        assertTrue(
            runCatching { foreignRedirect.feedSource.loadHome() }.exceptionOrNull() is SiteException.ParseError,
        )
    }

    @Test
    fun `xxcosplay gallery cache serves pages without refetch and force reload bypasses it`() = runTest {
        val http = FakeHttpClientAdapter().apply { stubHtml(album, detail) }
        val plugin = XxCosplaySitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail("$album?tracking=1")
        assertEquals(1, http.recordedRequests.size)
        assertTrue(http.recordedRequests.single().allowCache)

        val page = plugin.gallerySource.loadGalleryPage(detail, 2, forceReload = false)
        assertEquals(secondImage, page.imageUrl)
        assertEquals(1, http.recordedRequests.size)

        val cached = plugin.gallerySource.resolvePageImage("$album#2-1-1", preferOriginal = false, forceReload = false)
        assertEquals(secondImage, cached.imageUrl)
        assertEquals(1, http.recordedRequests.size)

        val forced = plugin.gallerySource.resolvePageImage("$album#2-1-1", preferOriginal = false, forceReload = true)
        assertEquals(secondImage, forced.imageUrl)
        assertEquals(2, http.recordedRequests.size)
        assertFalse(http.recordedRequests.last().allowCache)

        assertTrue(
            runCatching { plugin.gallerySource.loadGalleryPage(detail, 0, forceReload = false) }
                .exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching { plugin.gallerySource.loadGalleryPage(detail, 3, forceReload = false) }
                .exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching {
                plugin.gallerySource.loadGalleryDetail("https://example.invalid/albums/forest-light")
            }.exceptionOrNull() is SiteException.ParseError,
        )
    }

    @Test
    fun `xxcosplay search and directory handle missing pages and typed errors`() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$origin/search?q=missing", "", code = 404)
            stubHtml("$origin/search?q=forest", listing)
            stubHtml("$origin/tags", "<main><article><div class=\"grid\"><a href=\"/tags/forest\"><p>Forest</p><p>2 albums</p></a></div></article></main>")
            stubHtml("$origin/tags?page=5", "", code = 404)
        }
        val plugin = XxCosplaySitePlugin(http)

        val emptyQuery = plugin.searchSource.search(FeedRequest(SiteId.XXCOSPLAY, query = "  "))
        assertTrue(emptyQuery.items.isEmpty())
        assertEquals(0, http.recordedRequests.size)

        val missing = plugin.searchSource.search(FeedRequest(SiteId.XXCOSPLAY, query = "missing"))
        assertTrue(missing.items.isEmpty())
        assertFalse(missing.hasMore)

        plugin.searchSource.search(FeedRequest(SiteId.XXCOSPLAY, query = "forest"))
        plugin.searchSource.search(FeedRequest(SiteId.XXCOSPLAY, query = "forest"))
        val searchRequests = http.recordedRequests.filter { it.url.contains("/search?q=forest") }
        assertEquals(2, searchRequests.size)
        assertTrue(searchRequests.all { it.allowCache })

        val directory = plugin.directorySource.loadDirectory("tags", page = 1)
        assertEquals(1, directory.size)
        plugin.directorySource.loadDirectory("tags", page = 1)
        val directoryRequests = http.recordedRequests.filter { it.url == "$origin/tags" }
        assertEquals(2, directoryRequests.size)
        assertTrue(directoryRequests.all { it.allowCache })

        assertTrue(plugin.directorySource.loadDirectory("tags", page = 5).isEmpty())
        assertTrue(
            runCatching { plugin.directorySource.loadDirectory("unknown", page = 1) }
                .exceptionOrNull() is SiteException.Unsupported,
        )

        val limited = XxCosplaySitePlugin(FakeHttpClientAdapter().apply {
            stubDynamic("$origin/search?q=forest") { req ->
                SiteHttpResponse(
                    code = 429,
                    finalUrl = req.url,
                    headers = mapOf("Retry-After" to listOf("3")),
                )
            }
            stubHtml("$origin/tags", "", code = 429)
        })
        assertTrue(
            runCatching { limited.searchSource.search(FeedRequest(SiteId.XXCOSPLAY, query = "forest")) }
                .exceptionOrNull() is SiteException.RateLimited,
        )
        assertTrue(
            runCatching { limited.directorySource.loadDirectory("tags", page = 1) }
                .exceptionOrNull() is SiteException.RateLimited,
        )
    }

    @Test
    fun `xxcosplay video detail validates clips and keeps allowCache on repeated reads`() = runTest {
        val http = FakeHttpClientAdapter().apply { stubHtml(album, detail) }
        val plugin = XxCosplaySitePlugin(http)
        val first = plugin.videoSource.loadVideoDetail("$album#video-1")
        assertEquals("$media/clip.mp4", first.streams.single().url)
        plugin.videoSource.loadVideoDetail("$album#video-1")
        val videoRequests = http.recordedRequests.filter { it.url == album }
        assertEquals(2, videoRequests.size)
        assertTrue(videoRequests.all { it.allowCache })

        assertTrue(
            runCatching { plugin.videoSource.loadVideoDetail("https://example.invalid/albums/forest-light#video-1") }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val noVideo = XxCosplaySitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(album, "<html><body><main><article><header><h1>No Video</h1></header></article></main></body></html>")
        })
        assertTrue(
            runCatching { noVideo.videoSource.loadVideoDetail("$album#video-1") }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val missing = XxCosplaySitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(album, "", code = 404)
        })
        assertTrue(
            runCatching { missing.videoSource.loadVideoDetail("$album#video-1") }
                .exceptionOrNull() is SiteException.NotFound,
        )
    }
}
