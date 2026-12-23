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

class FoamGirlCapabilityFixturesTest {
    private val base = "https://foamgirl.net"
    private val uploads = "https://cdn.foamgirl.net/wp-content/uploads"
    private val postUrl = "$base/1200001.html"
    private val pageTwo = "$base/1200001_2.html"

    @Test
    fun `foamgirl maps http errors redirects and malformed detail to typed errors`() = runTest {
        suspend fun homeError(response: SiteHttpResponse) = runCatching {
            FoamGirlSitePlugin(FakeHttpClientAdapter().apply { stubDynamic("$base/") { response } })
                .feedSource.loadHome()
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

        val query = "$base/?post_type=post&s=missing"
        val search = FoamGirlSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(query, "gone", code = 404)
        })
        assertTrue(
            runCatching {
                search.searchSource.search(FeedRequest(SiteId.FOAMGIRL, query = "missing"))
            }.exceptionOrNull() is SiteException.NotFound,
        )

        val missingDetail = FoamGirlSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(postUrl, "gone", code = 404)
        })
        assertTrue(
            runCatching { missingDetail.gallerySource.loadGalleryDetail(postUrl) }
                .exceptionOrNull() is SiteException.NotFound,
        )
        assertTrue(
            runCatching {
                missingDetail.gallerySource.loadGalleryDetail("https://example.invalid/1200001.html")
            }.exceptionOrNull() is SiteException.ParseError,
        )

        val redirect = FoamGirlSitePlugin(FakeHttpClientAdapter().apply {
            stubDynamic(postUrl) { req ->
                SiteHttpResponse(
                    code = 200,
                    finalUrl = "$base/1200002.html",
                    body = gallery(pageOneContent()).toByteArray(),
                )
            }
        })
        assertTrue(
            runCatching { redirect.gallerySource.loadGalleryDetail(postUrl) }
                .exceptionOrNull() is SiteException.ParseError,
        )

        val emptyDetail = FoamGirlSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(postUrl, gallery("<p>no photos here</p>"))
        })
        assertTrue(
            runCatching { emptyDetail.gallerySource.loadGalleryDetail(postUrl) }
                .exceptionOrNull() is SiteException.ParseError,
        )
    }

    @Test
    fun `foamgirl content page cache hits without refetch and force reload bypasses it`() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$base/", listing(), fromCache = true)
            stubHtml(postUrl, gallery(pageOneContent()))
            stubHtml(pageTwo, gallery(pageTwoContent()))
        }
        val plugin = FoamGirlSitePlugin(http)
        val feed = plugin.feedSource.loadFeed(FeedRequest(SiteId.FOAMGIRL))
        assertTrue(feed.fromCache)
        assertEquals(1, http.recordedRequests.count { it.url == "$base/" })
        assertTrue(http.recordedRequests.single().allowCache)

        val detail = plugin.gallerySource.loadGalleryDetail(postUrl)
        assertEquals(3, detail.pageCount)
        assertEquals(pageTwo, detail.pages[2].pageUrl.substringBefore("#"))
        val firstResolve = plugin.gallerySource.resolvePageImage(detail.pages[2].pageUrl)
        assertEquals(pageTwoImage, firstResolve.imageUrl)
        val pageTwoRequests = http.recordedRequests.count { it.url == pageTwo }
        assertEquals(1, pageTwoRequests)
        assertTrue(http.recordedRequests.filter { it.url == pageTwo }.all { !it.allowCache })

        val cachedResolve = plugin.gallerySource.resolvePageImage(detail.pages[2].pageUrl)
        assertEquals(firstResolve.imageUrl, cachedResolve.imageUrl)
        assertEquals(pageTwoRequests, http.recordedRequests.count { it.url == pageTwo })

        val forced = plugin.gallerySource.resolvePageImage(detail.pages[2].pageUrl, forceReload = true)
        assertEquals(firstResolve.imageUrl, forced.imageUrl)
        assertEquals(pageTwoRequests + 1, http.recordedRequests.count { it.url == pageTwo })
        assertFalse(http.recordedRequests.last().allowCache)
    }

    private fun pageOneContent() = listOf(
        "<a class=\"imageclick-imgbox\" href=\"$uploads/2024/07/01/one.webp\"><img src=\"$uploads/2024/07/01/one.webp\"></a>",
        "<a class=\"imageclick-imgbox\" href=\"$uploads/2024/07/01/two.webp\"><img src=\"$uploads/2024/07/01/two.webp\"></a>",
        pager(),
    ).joinToString("\n")

    private val pageTwoImage = "$uploads/2024/07/01/three.webp"

    private fun pageTwoContent() =
        "<a class=\"imageclick-imgbox\" href=\"$pageTwoImage\"><img src=\"$pageTwoImage\"></a>"

    private fun pager() = """
        <div class="nav-links page_imges">
          <span class="page-numbers current">1</span>
          <a class="page-numbers" href="$pageTwo">2</a>
        </div>
    """.trimIndent()

    private fun gallery(content: String) = """
        <div class="s-article">
          <div class="item_title"><h1>Meadow &amp; Sky</h1></div>
          <div id="image_div">$content</div>
        </div>
    """.trimIndent()

    private fun listing() = """
        <ul id="index_ajax_list">
          <li class="i_list cxudy-list-formatimage">
            <a class="thumb-srcbox" href="$postUrl">
              <figure><img class="waitpic" src="$uploads/placeholder.gif" data-original="$uploads/cover.webp"></figure>
              <div class="postlist-imagenum"><span>4</span>P</div>
            </a>
            <div class="case_info"><a class="meta-title" href="$postUrl">Meadow &amp; Sky</a></div>
          </li>
        </ul>
    """.trimIndent()
}
