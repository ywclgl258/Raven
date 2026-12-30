package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FourKhdCapabilityFixturesTest {
    private val origin = "https://www.4khd.com"
    private val post = "$origin/content/04/sample-set.html"

    @Test
    fun `failed cold home retries into a usable album even when the popular channel stays down`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = FourKhdSitePlugin(http)
        http.stubHtml("$origin/", "unavailable", code = 500)
        assertTrue(suspendRunCatching { plugin.feedSource.loadHome() }.exceptionOrNull() is SiteException.Network)
        http.stubHtml("$origin/", listHtml("Retry"))
        http.stubHtml("$origin/pages/popular", "", code = 500)
        http.stubHtml(post, detailPage(1, 1))
        val home = plugin.feedSource.loadHome()
        val card = requireNotNull(home.primaryFeedPage).items.single()
        assertEquals("Retry", card.title)
        assertEquals(post, card.url)
        assertEquals("https://i0.wp.com/pic.4khd.com/fixture/cover.webp", card.coverUrl)
        assertTrue(plugin.descriptor.matchesMediaHost("i0.wp.com"))
        assertFalse(plugin.descriptor.matchesMediaHost("i0.wp.com.invalid"))
        val page = plugin.gallerySource.loadGalleryDetail(card.url).pages.first()
        val expected = "https://i0.wp.com/pic.4khd.com/set/1a.webp"
        assertEquals(expected, plugin.gallerySource.resolvePageImage(page.pageUrl).imageUrl)
        assertEquals(expected, plugin.gallerySource.resolvePageImage(page.pageUrl).imageUrl)
        assertEquals(1, http.recordedRequests.count { it.url == post })
        assertTrue(http.recordedRequests.none { request ->
            request.headers.keys.any { it.equals("Cookie", true) || it.equals("Authorization", true) }
        })
    }

    @Test
    fun `fourkhd maps http errors challenge and redirects to typed errors`() = runTest {
        val notFound = FourKhdSitePlugin(FakeHttpClientAdapter().apply { stubHtml("$origin/", "", code = 404) })
        assertTrue(
            runCatching { notFound.feedSource.loadFeed(FeedRequest(SiteId.FOURKHD)) }
                .exceptionOrNull() is SiteException.NotFound,
        )

        val unauthorized = FourKhdSitePlugin(FakeHttpClientAdapter().apply { stubHtml("$origin/", "", code = 401) })
        assertTrue(
            runCatching { unauthorized.feedSource.loadFeed(FeedRequest(SiteId.FOURKHD)) }
                .exceptionOrNull() is SiteException.AuthRequired,
        )

        val forbidden = FourKhdSitePlugin(FakeHttpClientAdapter().apply { stubHtml("$origin/", "", code = 403) })
        val forbiddenError = runCatching { forbidden.feedSource.loadFeed(FeedRequest(SiteId.FOURKHD)) }
            .exceptionOrNull()
        assertTrue(forbiddenError is SiteException.Forbidden)
        assertFalse((forbiddenError as SiteException.Forbidden).isChallenge)

        val challenge = FourKhdSitePlugin(FakeHttpClientAdapter().apply {
            stubDynamic("$origin/") {
                SiteHttpResponse(
                    code = 403,
                    finalUrl = "$origin/",
                    headers = mapOf("cf-mitigated" to listOf("challenge")),
                    body = "<title>Just a moment...</title>".toByteArray(),
                )
            }
        })
        val challengeError = runCatching { challenge.feedSource.loadFeed(FeedRequest(SiteId.FOURKHD)) }
            .exceptionOrNull()
        assertTrue(challengeError is SiteException.Forbidden)
        assertTrue((challengeError as SiteException.Forbidden).isChallenge)

        val limited = FourKhdSitePlugin(FakeHttpClientAdapter().apply {
            stubDynamic("$origin/") {
                SiteHttpResponse(
                    code = 429,
                    finalUrl = "$origin/",
                    headers = mapOf("Retry-After" to listOf("5")),
                )
            }
        })
        val rateError = runCatching { limited.feedSource.loadFeed(FeedRequest(SiteId.FOURKHD)) }
            .exceptionOrNull()
        assertTrue(rateError is SiteException.RateLimited)
        assertEquals(5L, (rateError as SiteException.RateLimited).retryAfterSeconds)

        val server = FourKhdSitePlugin(FakeHttpClientAdapter().apply { stubHtml("$origin/", "", code = 500) })
        assertTrue(
            runCatching { server.feedSource.loadFeed(FeedRequest(SiteId.FOURKHD)) }
                .exceptionOrNull() is SiteException.Network,
        )

        val rejectedUrl = FourKhdSitePlugin(FakeHttpClientAdapter())
        assertTrue(
            runCatching { rejectedUrl.gallerySource.loadGalleryDetail("https://example.invalid/content/04/x.html") }
                .exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching {
                requireNotNull(rejectedUrl.searchSource).search(
                    FeedRequest(SiteId.FOURKHD, query = "x", scope = SearchScope.AUTHOR),
                )
            }.exceptionOrNull() is SiteException.Unsupported,
        )

        val redirect = FourKhdSitePlugin(FakeHttpClientAdapter().apply {
            stubDynamic(post) {
                SiteHttpResponse(
                    code = 200,
                    finalUrl = "$origin/content/04/other-set.html",
                    body = detailPage(1, 2).toByteArray(),
                )
            }
        })
        assertTrue(
            runCatching { redirect.gallerySource.loadGalleryDetail(post) }
                .exceptionOrNull() is SiteException.ParseError,
        )
    }

    @Test
    fun `fourkhd caches content pages honors force reload and forwards cache flags`() = runTest {
        val http = FakeHttpClientAdapter()
        http.stubDynamic("$origin/") { req ->
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = listHtml("Cached Listing").toByteArray(),
                fromCache = true,
            )
        }
        http.stubDynamic(post) { req ->
            SiteHttpResponse(code = 200, finalUrl = post, body = detailPage(1, 2).toByteArray())
        }
        http.stubDynamic("$post/2") { req ->
            SiteHttpResponse(code = 200, finalUrl = "$post/2", body = detailPage(2, 2).toByteArray())
        }
        val plugin = FourKhdSitePlugin(http)
        val feed = plugin.feedSource.loadFeed(FeedRequest(SiteId.FOURKHD))
        assertEquals("Cached Listing", feed.items.single().title)
        assertTrue(feed.fromCache)
        assertTrue(http.recordedRequests.first().allowCache)

        val detail = plugin.gallerySource.loadGalleryDetail(post)
        assertEquals(4, detail.pageCount)
        assertEquals("$post/2#3-2-0", detail.pages[2].pageUrl)
        val firstPageRequests = http.recordedRequests.count { it.url == post }
        val secondPageRequests = http.recordedRequests.count { it.url == "$post/2" }
        assertTrue(http.recordedRequests.filter { it.url == post || it.url == "$post/2" }.all { !it.allowCache })
        assertEquals(1, firstPageRequests)
        assertEquals(1, secondPageRequests)

        val resolved = plugin.gallerySource.resolvePageImage(detail.pages[2].pageUrl)
        assertTrue(resolved.imageUrl.contains("/set/2a.webp"))
        assertEquals(secondPageRequests, http.recordedRequests.count { it.url == "$post/2" })

        plugin.gallerySource.resolvePageImage(detail.pages[2].pageUrl, forceReload = true)
        assertEquals(secondPageRequests + 1, http.recordedRequests.count { it.url == "$post/2" })
        assertFalse(http.recordedRequests.last().allowCache)
    }

    @Test
    fun `fourkhd link resolver normalizes and rejects unsupported paths`() {
        val plugin = FourKhdSitePlugin(FakeHttpClientAdapter())
        val resolver = plugin.linkResolver
        assertTrue(resolver.canHandle(post))
        assertFalse(resolver.canHandle("https://example.invalid/content/04/sample-set.html"))
        assertEquals(
            ResolvedLink.Gallery(SiteId.FOURKHD, "sample-set", post, pageIndex = 4),
            resolver.resolve("https://4khd.com/content/04/sample-set.html/2#4-2-0"),
        )
        val search = resolver.resolve("$origin/search/sample%20model/page/2") as ResolvedLink.Feed
        assertEquals("sample model", search.request.query)
        assertEquals(2, search.request.page)
        val popular = resolver.resolve("$origin/pages/popular?query-3-page=3") as ResolvedLink.Feed
        assertEquals(3, popular.request.page)
        assertNull(resolver.resolve("https://example.invalid/content/04/sample-set.html"))
        assertNull(resolver.resolve("$origin/content/04"))
        assertNull(resolver.canonicalize("https://example.invalid/content/04/sample-set.html"))
    }

    private fun listHtml(title: String) = """<ul><li class="wp-block-post">
        <h2 class="wp-block-post-title"><a href="$post">$title</a></h2>
        <figure><img src="https://i0.wp.com/pic.4khd.com/fixture/cover.webp"></figure>
    </li></ul>"""

    private fun detailPage(page: Int, totalPages: Int): String {
        val links = (1..totalPages).joinToString("") {
            if (it == page) """<li class="numpages current"><span>$it</span></li>"""
            else """<li class="numpages"><a class="page-numbers" href="$post/$it">$it</a></li>"""
        }
        return """<title>Sample Set</title>
            <div class="entry-content">
              <img src="https://i0.wp.com/pic.4khd.com/set/${page}a.webp">
              <img src="https://i0.wp.com/pic.4khd.com/set/${page}b.webp">
            </div>
            <ul class="page-links">$links</ul>"""
    }
}
