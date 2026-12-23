package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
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
 * P5 base-capability fixtures for Everia: shared gallery HTTP error mapping, content-page
 * cache/forceReload flags, search 404 empty semantics and link/route rejection.
 */
class EveriaCapabilityFixturesTest {
    private val origin = "https://everia.club"

    @Test
    fun `everia maps http errors and challenge to typed errors`() = runTest {
        suspend fun feedError(response: (com.raven.app.core.sitespi.SiteHttpRequest) -> SiteHttpResponse) =
            runCatching {
                EveriaSitePlugin(FakeHttpClientAdapter().apply { stubDynamic("$origin/") { response(it) } })
                    .feedSource.loadFeed(FeedRequest(SiteId.EVERIA, section = "latest"))
            }.exceptionOrNull()

        assertTrue(feedError { req -> SiteHttpResponse(404, req.url) } is SiteException.NotFound)
        assertTrue(feedError { req -> SiteHttpResponse(401, req.url) } is SiteException.AuthRequired)
        val forbidden = feedError { req -> SiteHttpResponse(403, req.url) }
        assertTrue(forbidden is SiteException.Forbidden)
        assertFalse((forbidden as SiteException.Forbidden).isChallenge)

        val challenge = feedError { req ->
            SiteHttpResponse(
                code = 403,
                finalUrl = req.url,
                headers = mapOf("cf-mitigated" to listOf("challenge")),
                body = "Just a moment...".toByteArray(),
            )
        }
        assertTrue(challenge is SiteException.Forbidden)
        assertTrue((challenge as SiteException.Forbidden).isChallenge)

        val limited = feedError { req ->
            SiteHttpResponse(
                code = 429,
                finalUrl = req.url,
                headers = mapOf("Retry-After" to listOf("5")),
            )
        }
        assertTrue(limited is SiteException.RateLimited)
        assertEquals(5L, (limited as SiteException.RateLimited).retryAfterSeconds)

        assertTrue(feedError { req -> SiteHttpResponse(500, req.url) } is SiteException.Network)

        val post = "$origin/2026/11/04/sample-set/"
        val redirect = EveriaSitePlugin(FakeHttpClientAdapter().apply {
            stubDynamic(post) { req ->
                SiteHttpResponse(
                    code = 200,
                    finalUrl = "$origin/2026/11/04/other-set/",
                    body = "<html></html>".toByteArray(),
                )
            }
        })
        assertTrue(
            runCatching { redirect.gallerySource.loadGalleryDetail(post) }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val missingPost = EveriaSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(post, "", code = 404)
        })
        assertTrue(
            runCatching { missingPost.gallerySource.loadGalleryDetail(post) }
                .exceptionOrNull() is SiteException.NotFound,
        )
    }

    @Test
    fun `everia content page cache hits without refetch and force reload bypasses it`() = runTest {
        val post = "$origin/2026/11/04/sample-set/"
        val page2 = "${post}2/"
        val page1Html = """
            <html><body><main><article class="blog-entry post">
              <h2 class="entry-title">Sample Set [4P]</h2>
              <div class="entry-content">
                <figure><img src="https://miya.fujibox.top/wp-content/uploads/2026/11/A1.webp"></figure>
                <figure><img src="https://miya.fujibox.top/wp-content/uploads/2026/11/A2.webp"></figure>
              </div>
              <div class="page-links">
                <span class="post-page-numbers current">1</span>
                <a class="post-page-numbers" href="$page2">2</a>
              </div>
            </article></main></body></html>
        """.trimIndent()
        val page2Html = """
            <html><body><main><article class="blog-entry post">
              <h2 class="entry-title">Sample Set [4P]</h2>
              <div class="entry-content">
                <figure><img src="https://miya.fujibox.top/wp-content/uploads/2026/11/B1.webp"></figure>
                <figure><img src="https://miya.fujibox.top/wp-content/uploads/2026/11/B2.webp"></figure>
              </div>
              <div class="page-links"><span class="post-page-numbers current">2</span></div>
            </article></main></body></html>
        """.trimIndent()
        val http = FakeHttpClientAdapter().apply {
            stubHtml(post, page1Html)
            stubHtml(page2, page2Html)
        }
        val plugin = EveriaSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail(post)
        assertEquals(4, detail.pageCount)
        val third = detail.pages[2]
        assertEquals("${page2}#3-2-0", third.pageUrl)

        val first = plugin.gallerySource.resolvePageImage(third.pageUrl, preferOriginal = false, forceReload = false)
        assertEquals("https://miya.fujibox.top/wp-content/uploads/2026/11/B1.webp", first.imageUrl)
        assertEquals(1, http.recordedRequests.count { it.url == page2 })

        val cached = plugin.gallerySource.resolvePageImage(third.pageUrl, preferOriginal = false, forceReload = false)
        assertEquals(first.imageUrl, cached.imageUrl)
        assertEquals(1, http.recordedRequests.count { it.url == page2 })

        val reloaded = plugin.gallerySource.resolvePageImage(third.pageUrl, preferOriginal = false, forceReload = true)
        assertEquals(first.imageUrl, reloaded.imageUrl)
        assertEquals(2, http.recordedRequests.count { it.url == page2 })
        assertTrue(http.recordedRequests.filter { it.url == page2 }.all { !it.allowCache })
    }

    @Test
    fun `everia rejects unsupported scope and invalid routes and keeps 404 search empty`() = runTest {
        val plugin = EveriaSitePlugin(FakeHttpClientAdapter())
        assertTrue(
            runCatching {
                requireNotNull(plugin.searchSource).search(
                    FeedRequest(SiteId.EVERIA, query = "sample", scope = SearchScope.AUTHOR),
                )
            }.exceptionOrNull() is SiteException.Unsupported,
        )
        assertTrue(
            runCatching { plugin.gallerySource.loadGalleryDetail("https://example.invalid/2026/11/04/sample/") }
                .exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching {
                plugin.gallerySource.resolvePageImage(
                    "https://example.invalid/2026/11/04/sample/",
                    preferOriginal = false,
                    forceReload = false,
                )
            }.exceptionOrNull() is SiteException.ParseError,
        )

        val empty = EveriaSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml("$origin/?s=missing", "", code = 404)
        })
        val page = requireNotNull(empty.searchSource).search(FeedRequest(SiteId.EVERIA, query = "missing"))
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)

        val resolver = plugin.linkResolver
        assertTrue(resolver.canHandle("$origin/?s=sample"))
        assertFalse(resolver.canHandle("https://example.invalid/2026/11/04/sample/"))
        val gallery = resolver.resolve("$origin/2026/11/04/sample/") as ResolvedLink.Gallery
        assertEquals("sample", gallery.id)
        assertEquals("$origin/2026/11/04/sample/", resolver.canonicalize("$origin/2026/11/04/sample/"))
        val feed = resolver.resolve("$origin/japan-gallery/") as ResolvedLink.Feed
        assertEquals("japan", feed.request.section)
        assertNull(resolver.resolve("$origin/about/"))
        assertNull(resolver.resolve("https://example.invalid/2026/11/04/sample/"))
    }
}
