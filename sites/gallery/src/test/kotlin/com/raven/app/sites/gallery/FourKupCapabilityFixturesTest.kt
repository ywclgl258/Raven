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

class FourKupCapabilityFixturesTest {
    private val base = "https://4kup.net"
    private val postUrl = "$base/sample-set-one/"

    @Test
    fun `fourkup maps http errors redirects and unsupported scopes to typed errors`() = runTest {
        suspend fun homeError(response: SiteHttpResponse) = runCatching {
            FourKupSitePlugin(FakeHttpClientAdapter().apply {
                stubDynamic("$base/") { response }
            }).feedSource.loadHome()
        }.exceptionOrNull()

        assertTrue(homeError(SiteHttpResponse(code = 404, finalUrl = "$base/")) is SiteException.NotFound)
        assertTrue(homeError(SiteHttpResponse(code = 401, finalUrl = "$base/")) is SiteException.AuthRequired)
        val plainForbidden = homeError(SiteHttpResponse(code = 403, finalUrl = "$base/"))
        assertTrue(plainForbidden is SiteException.Forbidden)
        assertFalse((plainForbidden as SiteException.Forbidden).isChallenge)
        val challenge = homeError(
            SiteHttpResponse(
                code = 403,
                finalUrl = "$base/",
                body = "<html>Checking your browser</html>".toByteArray(),
                headers = mapOf("Cf-Mitigated" to listOf("challenge")),
            ),
        )
        assertTrue(challenge is SiteException.Forbidden)
        assertTrue((challenge as SiteException.Forbidden).isChallenge)
        val limited = homeError(
            SiteHttpResponse(
                code = 429,
                finalUrl = "$base/",
                headers = mapOf("Retry-After" to listOf("6")),
            ),
        )
        assertTrue(limited is SiteException.RateLimited)
        assertEquals(6L, (limited as SiteException.RateLimited).retryAfterSeconds)
        assertTrue(homeError(SiteHttpResponse(code = 500, finalUrl = "$base/")) is SiteException.Network)

        val unsupportedHttp = FakeHttpClientAdapter()
        val unsupportedPlugin = FourKupSitePlugin(unsupportedHttp)
        assertTrue(
            runCatching {
                unsupportedPlugin.searchSource.search(
                    FeedRequest(SiteId.FOURKUP, query = "sample", scope = SearchScope.AUTHOR),
                )
            }.exceptionOrNull() is SiteException.Unsupported,
        )
        assertTrue(unsupportedHttp.recordedRequests.isEmpty())

        val missingSearch = FourKupSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml("$base/?s=missing", "gone", code = 404)
        })
        assertTrue(
            missingSearch.searchSource.search(FeedRequest(SiteId.FOURKUP, query = "missing")).items.isEmpty(),
        )

        val redirectedSearch = FourKupSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml("$base/?s=sample", listing(), finalUrl = "$base/category/other/")
        })
        assertTrue(
            runCatching {
                redirectedSearch.searchSource.search(FeedRequest(SiteId.FOURKUP, query = "sample"))
            }.exceptionOrNull() is SiteException.ParseError,
        )

        val plugin = FourKupSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(postUrl, postHtml())
        })
        assertTrue(
            runCatching { plugin.gallerySource.loadGalleryDetail("https://example.invalid/sample-set-one/") }
                .exceptionOrNull() is SiteException.ParseError,
        )
        assertTrue(
            runCatching { plugin.commentSource.loadComments("https://example.invalid/sample-set-one/", 0) }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val missingDetail = FourKupSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(postUrl, "gone", code = 404)
        })
        assertTrue(
            runCatching { missingDetail.gallerySource.loadGalleryDetail(postUrl) }
                .exceptionOrNull() is SiteException.NotFound,
        )
        assertTrue(
            runCatching { missingDetail.commentSource.loadComments(postUrl, 0) }
                .exceptionOrNull() is SiteException.NotFound,
        )

        val unauthorizedComments = FourKupSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(postUrl, "login", code = 401)
        })
        assertTrue(
            runCatching { unauthorizedComments.commentSource.loadComments(postUrl, 0) }
                .exceptionOrNull() is SiteException.AuthRequired,
        )

        val redirect = FourKupSitePlugin(FakeHttpClientAdapter().apply {
            stubDynamic(postUrl) {
                SiteHttpResponse(
                    code = 200,
                    finalUrl = "$base/other-set/",
                    body = postHtml().toByteArray(),
                )
            }
        })
        assertTrue(
            runCatching { redirect.gallerySource.loadGalleryDetail(postUrl) }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val emptyDetail = FourKupSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(postUrl, "<html><body><article><div class=\"entry-content\"><p>no images</p></div></article></body></html>")
        })
        assertTrue(
            runCatching { emptyDetail.gallerySource.loadGalleryDetail(postUrl) }
                .exceptionOrNull() is SiteException.ParseError,
        )
    }

    @Test
    fun `fourkup caches content pages and honors force reload and cache flags`() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$base/", listing(), fromCache = true)
            stubHtml("$base/?s=sample", listing(), fromCache = true)
            stubHtml("$base/tag/cosplay/", listing(), fromCache = true)
            stubHtml(postUrl, postHtml())
        }
        val plugin = FourKupSitePlugin(http)

        val feed = plugin.feedSource.loadFeed(FeedRequest(SiteId.FOURKUP))
        assertTrue(feed.fromCache)
        assertTrue(http.recordedRequests.single().allowCache)

        val search = plugin.searchSource.search(FeedRequest(SiteId.FOURKUP, query = "sample"))
        assertTrue(search.fromCache)
        assertTrue(http.recordedRequests.last().allowCache)

        val tag = plugin.searchSource.search(
            FeedRequest(SiteId.FOURKUP, query = "Cosplay", scope = SearchScope.TAG),
        )
        assertEquals(1, tag.items.size)
        assertEquals("$base/tag/cosplay/", http.recordedRequests.last().url)
        assertTrue(http.recordedRequests.last().allowCache)

        val detail = plugin.gallerySource.loadGalleryDetail(postUrl)
        assertEquals(2, detail.pageCount)
        assertEquals(1, http.recordedRequests.count { it.url == postUrl })
        assertFalse(http.recordedRequests.last().allowCache)

        val readerUrl = detail.pages[1].pageUrl
        val cached = plugin.gallerySource.resolvePageImage(readerUrl, preferOriginal = false, forceReload = false)
        assertEquals(detail.pages[1].imageUrl, cached.imageUrl)
        assertEquals(1, http.recordedRequests.count { it.url == postUrl })

        val forced = plugin.gallerySource.resolvePageImage(readerUrl, preferOriginal = false, forceReload = true)
        assertEquals(detail.pages[1].imageUrl, forced.imageUrl)
        assertEquals(2, http.recordedRequests.count { it.url == postUrl })
        assertFalse(http.recordedRequests.last().allowCache)
    }

    @Test
    fun `fourkup link resolver accepts site routes and rejects foreign or reserved paths`() {
        val plugin = FourKupSitePlugin(FakeHttpClientAdapter())
        val resolver = plugin.linkResolver

        val pageLink = resolver.resolve("$base/sample-set-one/2/#2-2-0") as ResolvedLink.Gallery
        assertEquals("sample-set-one", pageLink.id)
        assertEquals(2, pageLink.pageIndex)
        assertEquals(postUrl, pageLink.canonicalUrl)
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.FOURKUP, category = "coser")),
            resolver.resolve("$base/category/coser/"),
        )
        assertEquals(
            ResolvedLink.Feed(
                FeedRequest(SiteId.FOURKUP, query = "cosplay", scope = SearchScope.TAG, page = 2),
            ),
            resolver.resolve("$base/tag/cosplay/page/2/"),
        )
        assertEquals(
            "$base/page/2/",
            resolver.canonicalize("$base/page/2/"),
        )
        assertFalse(resolver.canHandle("https://example.invalid/sample-set-one/"))
        assertNull(resolver.resolve("https://example.invalid/sample-set-one/"))
        assertNull(resolver.canonicalize("https://example.invalid/sample-set-one/"))
        assertNull(resolver.resolve("$base/hot-of-week/"))
        assertNull(resolver.resolve("$base/about/"))
    }

    private fun listing() = """
        <!DOCTYPE html><html><body><div class="generate-columns-container">
          <article>
            <div class="post-thumbnail"><img src="https://blogger.googleusercontent.com/img/b/R29vZ2xl/fixture-one.webp" width="605" height="462" /></div>
            <h2 class="entry-title"><a href="$postUrl">Sample Set One</a></h2>
            <time class="entry-date" datetime="2026-11-02T20:18:13+00:00">November 2, 2026</time>
          </article>
        </div></body></html>
    """.trimIndent()

    private fun postHtml() = """
        <!DOCTYPE html><html><head><title>Sample Set One - 4kUp</title></head><body>
          <article class="post"><div class="entry-content">
            <div id="gallery">
              <div class="item"><a class="thumb-photo" href="https://blogger.googleusercontent.com/img/b/R29vZ2xl/a/fixture-001.webp"><img data-src="https://blogger.googleusercontent.com/img/b/R29vZ2xl/a/fixture-001-thumb.webp" src="data:image/gif;base64,R0lGODlhAQABAIAAAP" width="1067" height="1600" /></a></div>
              <div class="item"><a class="thumb-photo" href="https://blogger.googleusercontent.com/img/b/R29vZ2xl/a/fixture-002.webp"><img data-src="https://blogger.googleusercontent.com/img/b/R29vZ2xl/a/fixture-002-thumb.webp" src="data:image/gif;base64,R0lGODlhAQABAIAAAP" width="1067" height="1600" /></a></div>
            </div>
          </div></article>
        </body></html>
    """.trimIndent()
}
