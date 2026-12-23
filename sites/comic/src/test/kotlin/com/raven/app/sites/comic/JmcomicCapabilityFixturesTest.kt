package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5 base-capability fixtures for JMComic: error mapping, no-stale-response behavior,
 * route-keyed chapter cache, malformed chapter metadata, read-only comments and link parsing.
 */
class JmcomicCapabilityFixturesTest {
    private val host = "jmcomic-zzz.one"

    private fun probeAnd(pageHandler: suspend (SiteHttpRequest) -> SiteHttpResponse) =
        FakeHttpClientAdapter().apply {
            onMatch({ it.url == "https://$host/albums?o=mr" }) { req ->
                FakeHttpClientAdapter.htmlResponse(req.url, jmCatalogueHtml(host))
            }
            onMatch({ it.url.startsWith("https://") && it.url.contains("/albums?o=mr&page=2") }, pageHandler)
        }

    @Test
    fun `jmcomic maps rate limit not found forbidden and empty bodies to typed errors`() = runTest {
        val limited = probeAnd { req ->
            SiteHttpResponse(
                code = 429,
                finalUrl = req.url,
                headers = mapOf("Retry-After" to listOf("17")),
            )
        }
        val rateError = runCatching {
            JmcomicSitePlugin(limited).feedSource.loadFeed(FeedRequest(SiteId.JMCOMIC, page = 2))
        }.exceptionOrNull()
        assertTrue("expected RateLimited, got $rateError", rateError is SiteException.RateLimited)
        assertEquals(17L, (rateError as SiteException.RateLimited).retryAfterSeconds)
        assertEquals(4, limited.recordedRequests.count { it.url.contains("/albums?o=mr&page=2") })

        val missing = probeAnd { req -> SiteHttpResponse(code = 404, finalUrl = req.url) }
        val notFound = runCatching {
            JmcomicSitePlugin(missing).feedSource.loadFeed(FeedRequest(SiteId.JMCOMIC, page = 2))
        }.exceptionOrNull()
        assertTrue("expected NotFound, got $notFound", notFound is SiteException.NotFound)
        assertEquals(1, missing.recordedRequests.count { it.url.contains("/albums?o=mr&page=2") })

        val forbidden = probeAnd { req -> SiteHttpResponse(code = 401, finalUrl = req.url) }
        val authError = runCatching {
            JmcomicSitePlugin(forbidden).feedSource.loadFeed(FeedRequest(SiteId.JMCOMIC, page = 2))
        }.exceptionOrNull()
        assertTrue("expected Forbidden, got $authError", authError is SiteException.Forbidden)
        assertFalse((authError as SiteException.Forbidden).isChallenge)

        val empty = probeAnd { req -> SiteHttpResponse(code = 200, finalUrl = req.url, body = ByteArray(0)) }
        val emptyError = runCatching {
            JmcomicSitePlugin(empty).feedSource.loadFeed(FeedRequest(SiteId.JMCOMIC, page = 2))
        }.exceptionOrNull()
        assertTrue("expected Network for empty body, got $emptyError", emptyError is SiteException.Network)
    }

    @Test
    fun `jmcomic feed and search never serve stale cached responses and home degrades when popular fails`() = runTest {
        var title = "Feed First"
        val http = FakeHttpClientAdapter()
        http.onMatch({ it.url == "https://$host/albums?o=mr" }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                jmCatalogueHtml(host).replace("JM Sample Album", title),
            )
        }
        val plugin = JmcomicSitePlugin(http)
        val first = plugin.feedSource.loadFeed(FeedRequest(SiteId.JMCOMIC))
        title = "Feed Second"
        val second = plugin.feedSource.loadFeed(FeedRequest(SiteId.JMCOMIC))
        assertEquals("Feed First", first.items.single().title)
        assertEquals("Feed Second", second.items.single().title)
        assertTrue(http.recordedRequests.all { !it.allowCache })

        var searchTitle = "Search First"
        http.onMatch({ it.url.contains("/search/photos") }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                """
                <html><body><div class="list-col">
                  <div class="thumb-overlay-albums"><a href="/album/500001/sample">
                    <img data-original="https://cdn-msp.18comic.ink/media/albums/500001.jpg" />
                  </a></div>
                  <span class="video-title">$searchTitle</span>
                </div></body></html>
                """.trimIndent(),
            )
        }
        val searchFirst = plugin.searchSource.search(FeedRequest(SiteId.JMCOMIC, query = "elf"))
        searchTitle = "Search Second"
        val searchSecond = plugin.searchSource.search(
            FeedRequest(SiteId.JMCOMIC, query = "elf", scope = SearchScope.ALL),
        )
        assertEquals("Search First", searchFirst.items.single().title)
        assertEquals("Search Second", searchSecond.items.single().title)

        val homeHttp = FakeHttpClientAdapter()
        homeHttp.onMatch({ it.url == "https://$host/albums?o=mr" }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                jmCatalogueHtml(host).replace("JM Sample Album", "Latest Home"),
            )
        }
        homeHttp.onMatch({ it.url == "https://$host/albums?o=mp" }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                jmCatalogueHtml(host).replace("JM Sample Album", "Popular Home"),
            )
        }
        val home = JmcomicSitePlugin(homeHttp).feedSource.loadHome()
        assertEquals("popular", home.sections.single().id)
        assertEquals("Popular Home", home.heroItems.first().title)
        assertEquals("Latest Home", home.primaryFeedPage?.items?.single()?.title)

        val degraded = FakeHttpClientAdapter()
        degraded.onMatch({ it.url == "https://$host/albums?o=mr" }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmCatalogueHtml(host))
        }
        degraded.onMatch({ it.url.contains("/albums?o=mp") }) { req ->
            SiteHttpResponse(code = 502, finalUrl = req.url)
        }
        val degradedHome = JmcomicSitePlugin(degraded).feedSource.loadHome()
        assertTrue(degradedHome.sections.isEmpty())
        assertEquals("JM Sample Album", degradedHome.heroItems.single().title)
        assertEquals("JM Sample Album", degradedHome.primaryFeedPage?.items?.single()?.title)
    }

    @Test
    fun `jmcomic album chapter list is fresh while photo chapter cache follows route key and force reload`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ it.url == "https://$host/albums?o=mr" }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmCatalogueHtml(host))
        }
        http.onMatch({ it.url == "https://$host/album/500001" }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmAlbumHtml())
        }
        http.onMatch({ it.url.startsWith("https://$host/photo/500010") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmChapterHtml(500010L))
        }
        val plugin = JmcomicSitePlugin(http)
        assertEquals(2, plugin.seriesSource.loadChapters("500001").size)
        assertEquals(2, plugin.seriesSource.loadChapters("500001").size)
        assertEquals(2, http.recordedRequests.count { it.url == "https://$host/album/500001" })

        val photoUrl = "https://$host/photo/500010#1"
        plugin.gallerySource.resolvePageImage(photoUrl, preferOriginal = false, forceReload = false)
        plugin.gallerySource.resolvePageImage(photoUrl, preferOriginal = false, forceReload = false)
        assertEquals(1, http.recordedRequests.count { it.url.contains("/photo/500010") })

        plugin.gallerySource.resolvePageImage(photoUrl, preferOriginal = false, forceReload = true)
        assertEquals(2, http.recordedRequests.count { it.url.contains("/photo/500010") })

        http.routeKey = "route-after-network-change"
        plugin.gallerySource.resolvePageImage(photoUrl, preferOriginal = false, forceReload = false)
        assertEquals(3, http.recordedRequests.count { it.url.contains("/photo/500010") })

        var paymentNotice = true
        val failed = FakeHttpClientAdapter()
        failed.onMatch({ it.url == "https://$host/albums?o=mr" }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmCatalogueHtml(host))
        }
        failed.onMatch({ it.url.startsWith("https://$host/photo/500010") }) { req ->
            if (paymentNotice) {
                FakeHttpClientAdapter.htmlResponse(
                    req.url,
                    """<h1 class="pull-left">Example</h1>
                       <div class="scramble-page thewayhome"><span><a href="/payment?from=reader">
                       <img src="/notice.jpg"></a></span></div>""".trimIndent(),
                )
            } else {
                FakeHttpClientAdapter.htmlResponse(req.url, jmChapterHtml(500010L))
            }
        }
        val failingPlugin = JmcomicSitePlugin(failed)
        val error = runCatching {
            failingPlugin.gallerySource.resolvePageImage(photoUrl, preferOriginal = false, forceReload = false)
        }.exceptionOrNull()
        assertTrue("expected Unsupported, got $error", error is SiteException.Unsupported)
        paymentNotice = false
        assertNotNull(
            failingPlugin.gallerySource.resolvePageImage(photoUrl, preferOriginal = false, forceReload = false),
        )
        assertEquals(2, failed.recordedRequests.count { it.url.contains("/photo/500010") })
    }

    @Test
    fun `jmcomic rejects malformed chapter image metadata and reports a missing album chapter`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ it.url == "https://$host/albums?o=mr" }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmCatalogueHtml(host))
        }
        http.onMatch({ it.url == "https://$host/album/500001" }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmAlbumHtml())
        }
        http.onMatch({ it.url.startsWith("https://$host/photo/500010") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, jmChapterHtml(500010L))
        }
        val plugin = JmcomicSitePlugin(http)

        val wrongPath = FakeHttpClientAdapter()
        wrongPath.onMatch({ it.url.startsWith("https://$host/photo/500010") }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                jmChapterHtml(500010L).replace("/photos/500010/00001.webp", "/photos/999999/00001.webp"),
            )
        }
        val pathError = runCatching { JmcomicSitePlugin(wrongPath).loadChapter("500010", false) }.exceptionOrNull()
        assertTrue("expected ParseError for foreign image path, got $pathError", pathError is SiteException.ParseError)

        val noScrambleId = FakeHttpClientAdapter()
        noScrambleId.onMatch({ it.url.startsWith("https://$host/photo/500010") }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                jmChapterHtml(500010L).replace("var scramble_id = 220980;", ""),
            )
        }
        val scrambleError = runCatching {
            JmcomicSitePlugin(noScrambleId).loadChapter("500010", false)
        }.exceptionOrNull()
        assertTrue(
            "expected ParseError for missing scramble_id, got $scrambleError",
            scrambleError is SiteException.ParseError,
        )

        val missing = plugin.gallerySource.loadGalleryDetail("https://$host/photo/999999#album=500001")
        assertEquals(0, missing.pageCount)
        assertEquals("chapter-999999", missing.item.extra["missingChapterId"])
        assertEquals("https://$host/album/500001#chapters", missing.chaptersUrl)
        assertTrue(http.recordedRequests.none { it.url.contains("/photo/999999") })
    }

    @Test
    fun `jmcomic comments load read-only from album pages and reject non-album or login-gated contexts`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ it.url == "https://$host/album/500001" }) { req ->
            val body = jmAlbumHtml().replace(
                "</body>",
                """
                <div id="comment-block">
                  <div class="timeline-item" data-cid="c-1">
                    <div class="timeline-username">Alice</div>
                    <div class="timeline-date">2026-01-01</div>
                    <div class="timeline-content">First comment</div>
                  </div>
                  <div class="timeline-item"><div class="timeline-content">Synthetic row</div></div>
                </div>
                </body>
                """.trimIndent(),
            )
            FakeHttpClientAdapter.htmlResponse(req.url, body)
        }
        val plugin = JmcomicSitePlugin(http)
        val page = plugin.commentSource.loadComments("https://$host/album/500001", 0)
        assertEquals(listOf("c-1", "jm-c-2"), page.comments.map { it.id })
        assertEquals("500001", page.targets?.subjectId)
        assertEquals(setOf("c-1"), page.targets?.replyCounts?.keys)

        val photoError = runCatching {
            plugin.commentSource.loadComments("https://$host/photo/500010", 0)
        }.exceptionOrNull()
        assertTrue("expected Unsupported for photo without album context, got $photoError", photoError is SiteException.Unsupported)
        val badAlbum = runCatching {
            plugin.commentSource.loadComments("https://$host/album/not-an-id", 0)
        }.exceptionOrNull()
        assertTrue("expected ParseError for malformed album id, got $badAlbum", badAlbum is SiteException.ParseError)

        val gated = FakeHttpClientAdapter()
        gated.onMatch({ it.url == "https://$host/album/500001" }) { req ->
            SiteHttpResponse(
                code = 302,
                finalUrl = req.url,
                headers = mapOf("Location" to listOf("/login")),
            )
        }
        val authError = runCatching {
            JmcomicSitePlugin(gated).commentSource.loadComments("https://$host/album/500001", 0)
        }.exceptionOrNull()
        assertTrue("expected AuthRequired for login redirect, got $authError", authError is SiteException.AuthRequired)
        assertEquals(1, gated.recordedRequests.size)
    }

    @Test
    fun `jmcomic link resolver rejects foreign hosts and malformed resource links`() {
        val resolver = JmcomicSitePlugin(FakeHttpClientAdapter()).linkResolver
        assertFalse(resolver.canHandle("https://example.invalid/album/500001"))
        assertNull(resolver.resolve("https://example.invalid/album/500001"))
        assertNull(resolver.resolve("https://$host/album/abc"))
        assertNull(resolver.resolve("https://$host/photo/0"))
        assertNull(resolver.resolve("https://$host/albums-index-page-1.html"))
    }
}
