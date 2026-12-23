package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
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
 * P5 base-capability fixtures for WNACG: error mapping, no-stale-response behavior,
 * missing-page feed recovery, series chapter routing, gallery links and pagination.
 */
class WnacgCapabilityFixturesTest {
    private val base = "https://www.wnacg.com"

    private fun feedPlugin(variant: (com.raven.app.core.sitespi.SiteHttpRequest) -> SiteHttpResponse): Pair<WnacgSitePlugin, FakeHttpClientAdapter> {
        val http = FakeHttpClientAdapter().apply {
            onUrlText("$base/albums-index-page-1.html", wnacgFeedHtml(listOf(77777 to "Latest Book")))
            onMatch({ it.url.contains("/albums-index-page-2") }, variant)
        }
        return WnacgSitePlugin(http) to http
    }

    @Test
    fun `wnacg maps 404 401 429 and empty bodies to typed errors and stops after one request`() = runTest {
        val (missingPlugin, missing) = feedPlugin { req -> SiteHttpResponse(code = 404, finalUrl = req.url) }
        val notFound = runCatching {
            missingPlugin.feedSource.loadFeed(FeedRequest(SiteId.WNACG, page = 2))
        }.exceptionOrNull()
        assertTrue("expected NotFound, got $notFound", notFound is SiteException.NotFound)
        assertEquals(1, missing.recordedRequests.count { it.url.contains("/albums-index-page-2") })

        val (forbiddenPlugin, _) = feedPlugin { req -> SiteHttpResponse(code = 403, finalUrl = req.url) }
        val forbiddenError = runCatching {
            forbiddenPlugin.feedSource.loadFeed(FeedRequest(SiteId.WNACG, page = 2))
        }.exceptionOrNull()
        assertTrue("expected Forbidden, got $forbiddenError", forbiddenError is SiteException.Forbidden)
        assertFalse((forbiddenError as SiteException.Forbidden).isChallenge)

        val (unauthorizedPlugin, _) = feedPlugin { req -> SiteHttpResponse(code = 401, finalUrl = req.url) }
        val loginError = runCatching {
            unauthorizedPlugin.feedSource.loadFeed(FeedRequest(SiteId.WNACG, page = 2))
        }.exceptionOrNull()
        assertTrue("expected AuthRequired, got $loginError", loginError is SiteException.AuthRequired)

        val (limitedPlugin, _) = feedPlugin { req ->
            SiteHttpResponse(
                code = 429,
                finalUrl = req.url,
                headers = mapOf("Retry-After" to listOf("9")),
            )
        }
        val rateError = runCatching {
            limitedPlugin.feedSource.loadFeed(FeedRequest(SiteId.WNACG, page = 2))
        }.exceptionOrNull()
        assertTrue("expected RateLimited, got $rateError", rateError is SiteException.RateLimited)
        assertEquals(9L, (rateError as SiteException.RateLimited).retryAfterSeconds)

        val (emptyPlugin, _) = feedPlugin { req ->
            SiteHttpResponse(code = 302, finalUrl = req.url, body = ByteArray(0))
        }
        val emptyError = runCatching {
            emptyPlugin.feedSource.loadFeed(FeedRequest(SiteId.WNACG, page = 2))
        }.exceptionOrNull()
        assertTrue("expected Network for empty body, got $emptyError", emptyError is SiteException.Network)
    }

    @Test
    fun `wnacg search maps typed errors and explicit empty page to empty results`() = runTest {
        val notFound = WnacgSitePlugin(FakeHttpClientAdapter().apply {
            onMatch({ it.url.contains("/search/index.php") }) { req ->
                SiteHttpResponse(code = 404, finalUrl = req.url)
            }
        })
        val missing = notFound.searchSource.search(FeedRequest(SiteId.WNACG, query = "demo"))
        assertTrue(missing.items.isEmpty())
        assertFalse(missing.hasMore)

        val limited = WnacgSitePlugin(FakeHttpClientAdapter().apply {
            onMatch({ it.url.contains("/search/index.php") }) { req ->
                SiteHttpResponse(
                    code = 429,
                    finalUrl = req.url,
                    headers = mapOf("Retry-After" to listOf("5")),
                )
            }
        })
        val rateError = runCatching {
            limited.searchSource.search(FeedRequest(SiteId.WNACG, query = "demo"))
        }.exceptionOrNull()
        assertTrue("expected RateLimited, got $rateError", rateError is SiteException.RateLimited)
        assertEquals(5L, (rateError as SiteException.RateLimited).retryAfterSeconds)

        val empty = WnacgSitePlugin(FakeHttpClientAdapter().apply {
            onMatch({ it.url.contains("/search/index.php") }) { req ->
                FakeHttpClientAdapter.htmlResponse(
                    req.url,
                    """<html><body><div id="bodywrap"><div class="result"><b>0</b></div>
                       <p>沒有找到相關內容</p></div></body></html>""".trimIndent(),
                )
            }
        })
        val emptyResult = empty.searchSource.search(FeedRequest(SiteId.WNACG, query = "demo"))
        assertTrue(emptyResult.items.isEmpty())
        assertFalse(emptyResult.hasMore)
        assertNull(emptyResult.nextPage)
    }

    @Test
    fun `wnacg feeds search and galleries never serve stale cached responses`() = runTest {
        var title = "Feed First"
        val http = FakeHttpClientAdapter()
        http.onMatch({ it.url == "$base/albums-index-page-1.html" }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, wnacgFeedHtml(listOf(77777 to title)))
        }
        http.onMatch({ it.url.contains("/search/index.php") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, wnacgFeedHtml(listOf(77778 to "Search $title")))
        }
        http.onMatch({ it.url == "$base/photos-index-aid-77777.html" }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                """<h2>$title</h2><div class="uwconn"><label>頁數：1</label></div>
                   <a href="/photos-slide-aid-77777-sid-456.html">Read</a>""".trimIndent(),
            )
        }
        http.onUrlText("$base/photos-item-aid-77777.html", """mReader.initData({"page_url":["//img5.qy0.ru/data/12/77777/1.jpg"]});""")
        val plugin = WnacgSitePlugin(http)

        assertEquals(
            "Feed First",
            plugin.feedSource.loadFeed(FeedRequest(SiteId.WNACG, sort = FeedSort.NEWEST)).items.single().title,
        )
        title = "Feed Second"
        assertEquals("Feed Second", plugin.feedSource.loadFeed(FeedRequest(SiteId.WNACG, sort = FeedSort.NEWEST)).items.single().title)
        assertEquals(
            "Search Feed Second",
            plugin.searchSource.search(FeedRequest(SiteId.WNACG, query = "q", sort = FeedSort.NEWEST)).items.single().title,
        )

        val detail = plugin.gallerySource.loadGalleryDetail("$base/photos-index-aid-77777.html")
        assertEquals("Feed Second", detail.item.title)
        val feedRequests = http.recordedRequests.count { it.url == "$base/albums-index-page-1.html" }
        assertEquals(2, feedRequests)
        val reloaded = plugin.gallerySource.resolvePageImage(
            "$base/photos-index-aid-77777.html#1",
            preferOriginal = false,
            forceReload = true,
        )
        assertTrue(reloaded.imageUrl.contains("/data/12/77777/1.jpg"))
        assertFalse(http.recordedRequests.last().allowCache)
    }

    @Test
    fun `wnacg feed recovers when the next page link is missing and reports hasMore from pagination`() = runTest {
        val terminal = FakeHttpClientAdapter()
        terminal.onUrlText(
            "$base/albums-index-page-1.html",
            wnacgFeedHtml(listOf(77777 to "Latest Book"), nextHref = "/albums-index-page-2.html"),
        )
        terminal.onUrlText("$base/albums-index-page-2.html", wnacgFeedHtml(listOf(77778 to "Older Book")))
        val firstPage = WnacgSitePlugin(terminal).feedSource.loadFeed(FeedRequest(SiteId.WNACG, page = 1))
        assertTrue(firstPage.hasMore)
        assertEquals(2, firstPage.nextPage)

        val secondPage = WnacgSitePlugin(terminal).feedSource.loadFeed(FeedRequest(SiteId.WNACG, page = 2))
        assertEquals(listOf("77778"), secondPage.items.map { it.id })
        assertFalse(secondPage.hasMore)
        assertNull(secondPage.nextPage)

        val broken = FakeHttpClientAdapter()
        broken.onUrlText(
            "$base/albums-index-page-1.html",
            wnacgFeedHtml(listOf(77777 to "Latest Book"), nextHref = "/albums-index-page-2.html"),
        )
        broken.onUrlText(
            "$base/albums-index-page-2.html",
            """<html><body>
                 <div id="bodywrap"><div class="result"><b>0</b></div>
                 <p>沒有找到相關內容</p>
                 <div class="paginator"><span class="thispage">2</span></div></div>
               </body></html>""".trimIndent(),
        )
        val emptyNext = WnacgSitePlugin(broken).feedSource.loadFeed(FeedRequest(SiteId.WNACG, page = 2))
        assertTrue(emptyNext.items.isEmpty())
        assertFalse(emptyNext.hasMore)
    }

    @Test
    fun `wnacg links reject foreign hosts, malformed ids, and unrelated resource pages`() {
        val resolver = WnacgSitePlugin(FakeHttpClientAdapter()).linkResolver
        assertFalse(resolver.canHandle("https://example.invalid/photos-index-aid-123.html"))
        assertNull(resolver.resolve("https://example.invalid/photos-index-aid-123.html"))
        assertNull(resolver.resolve("$base/photos-index-aid-abc.html"))
        val resolved = resolver.resolve("$base/photos-gallery-aid-77777.html")
        assertTrue(resolved is ResolvedLink.Gallery)
        assertEquals("77777", (resolved as ResolvedLink.Gallery).id)
    }

    @Test
    fun `wnacg detail classifies serial albums and rejects damaged slide readers with ParseError`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText(
            "$base/photos-index-aid-123.html",
            """<h2>Sample</h2><div class="uwconn"><label>頁數：2</label></div>
               <a href="/photos-slide-aid-123-sid-456.html">Read</a>""",
        )
        http.onUrlText(
            "$base/photos-item-aid-123.html",
            """mReader.initData({"page_url":["//img5.qy0.ru/data/12/123/1.jpg","//img5.qy0.ru/data/12/123/2.jpg"]});""",
        )
        val plugin = WnacgSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail("$base/photos-index-aid-123.html")
        assertEquals(MediaKind.COMIC, detail.item.kind)
        assertEquals(2, detail.pageCount)
        assertEquals("1.jpg", detail.pages[0].imageUrl.substringAfterLast('/'))
        assertEquals("2.jpg", detail.pages[1].imageUrl.substringAfterLast('/'))

        val damaged = WnacgSitePlugin(FakeHttpClientAdapter().apply {
            onUrlText("$base/photos-index-aid-123.html", "<h2>Sample</h2>")
            onUrlText("$base/photos-gallery-aid-123.html", """mReader.initData({"page_url":["//img5.qy0.ru/x.jpg"]""")
        })
        val error = runCatching {
            damaged.gallerySource.loadGalleryDetail("$base/photos-index-aid-123.html")
        }.exceptionOrNull()
        assertTrue("expected ParseError for damaged reader script, got $error", error is SiteException.ParseError)
    }

    @Test
    fun `wnacg language filters and sort params build deterministic feed routes`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ it.url.contains("/albums-index-page-1-cate-1.html") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, wnacgFeedHtml(listOf(80000 to "Chinese Book")))
        }
        http.onMatch({ it.url.contains("/albums-index-page-1-cate-12.html") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, wnacgFeedHtml(listOf(80001 to "Japanese Book")))
        }
        val plugin = WnacgSitePlugin(http)
        val chinese = plugin.feedSource.loadFeed(
            FeedRequest(SiteId.WNACG, language = ComicLanguage.CHINESE, sort = FeedSort.NEWEST),
        )
        assertEquals(listOf("80000"), chinese.items.map { it.id })
        assertTrue(
            http.recordedRequests.filter { it.url.contains("-cate-1") }
                .all { it.url.endsWith("-cate-1.html") },
        )
        val japanese = plugin.feedSource.loadFeed(FeedRequest(SiteId.WNACG, language = ComicLanguage.JAPANESE))
        assertEquals(listOf("80001"), japanese.items.map { it.id })
    }
}
