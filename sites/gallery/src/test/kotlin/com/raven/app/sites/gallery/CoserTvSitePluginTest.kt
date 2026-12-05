package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoserTvSitePluginTest {

    @Test
    fun feedReadsCardsPaginationAndRouteVariants() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/latest/", listing("sample-post"), fromCache = true)
            stubHtml("$BASE/latest/?page=2", listing("second-post"))
            stubHtml("$BASE/search/?q=sparkle", listing("search-post"))
            stubHtml("$BASE/search/?q=nothing", "<html><body><ul class=\"post-grid\"></ul></body></html>")
        }
        val plugin = CoserTvSitePlugin(http)
        val home = plugin.feedSource.loadHome()
        val page = requireNotNull(home.primaryFeedPage)

        val item = page.items.single()
        assertEquals(SiteId.COSERTV, item.siteId)
        assertEquals("sample-post", item.id)
        assertEquals("$BASE/post/sample-post/", item.url)
        assertEquals("Sample Post", item.title)
        assertEquals("$CDN/thumbs/a/0/md.webp", item.coverUrl)
        assertEquals("sparkle", item.tags.single().label)
        assertEquals(5, page.totalPages)
        assertEquals(2, page.nextPage)
        assertTrue(home.fromCache)

        assertEquals(
            "$BASE/latest/?page=2",
            plugin.resolveFeedUrl(FeedRequest(SiteId.COSERTV, section = "latest", page = 2)),
        )
        assertEquals(
            "$BASE/trending/?page=2",
            plugin.resolveFeedUrl(FeedRequest(SiteId.COSERTV, section = "trending", page = 2)),
        )
        assertEquals(
            "$BASE/most-viewed/",
            plugin.resolveFeedUrl(FeedRequest(SiteId.COSERTV, sort = FeedSort.VIEWS)),
        )
        assertEquals(
            "$BASE/search/?q=sparkle&page=2",
            plugin.resolveFeedUrl(FeedRequest(SiteId.COSERTV, query = "sparkle", page = 2)),
        )
        assertEquals(
            "$BASE/tag/sparkle/",
            plugin.resolveFeedUrl(
                FeedRequest(SiteId.COSERTV, query = "sparkle", scope = SearchScope.TAG),
            ),
        )
        assertNull(plugin.resolveFeedUrl(FeedRequest(SiteId.COSERTV, category = "cosplay")))

        val search = plugin.searchSource.search(FeedRequest(SiteId.COSERTV, query = "sparkle"))
        assertEquals("search-post", search.items.single().id)
        val empty = plugin.searchSource.search(FeedRequest(SiteId.COSERTV, query = "nothing"))
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
    }

    @Test
    fun galleryReadsGalleryJsonAndVideoStillFallback() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/post/sample-post/", detail(withGallery = true))
            stubHtml("$BASE/post/video-post/", detail(withGallery = false))
        }
        val plugin = CoserTvSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail("$BASE/post/sample-post/")

        assertEquals("sample-post", detail.item.id)
        assertEquals("Sample Post", detail.item.title)
        assertEquals(2, detail.pageCount)
        assertEquals("$CDN/thumbs/a/0/lg.webp", detail.pages[0].imageUrl)
        assertEquals("$CDN/thumbs/a/0/md.webp", detail.pages[0].thumbUrl)
        assertEquals("$BASE/post/sample-post/#img-2", detail.pages[1].pageUrl)
        assertEquals(setOf("sparkle", "Honkai: Star Rail"), detail.tags.map { it.label }.toSet())

        val coldPlugin = CoserTvSitePlugin(http)
        val resolved = coldPlugin.gallerySource.resolvePageImage(detail.pages[1].pageUrl)
        assertEquals("$CDN/thumbs/a/1/lg.webp", resolved.imageUrl)

        val videoOnly = plugin.gallerySource.loadGalleryDetail("$BASE/post/video-post/")
        assertEquals(1, videoOnly.pageCount)
        assertEquals("$CDN/thumbs/v/0/md.webp", videoOnly.pages.single().imageUrl)
        assertTrue(videoOnly.description.contains("剧照预览"))

        assertEquals(
            ResolvedLink.Gallery(SiteId.COSERTV, "sample-post", "$BASE/post/sample-post/"),
            plugin.linkResolver.resolve("$BASE/post/sample-post/?ref=share"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.COSERTV, section = "trending", sort = FeedSort.TRENDING, page = 2)),
            plugin.linkResolver.resolve("$BASE/trending/?page=2"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.COSERTV, query = "sparkle", scope = SearchScope.TAG, page = 1)),
            plugin.linkResolver.resolve("$BASE/tag/sparkle/"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.COSERTV, query = "sparkle", page = 2)),
            plugin.linkResolver.resolve("$BASE/search/?q=sparkle&page=2"),
        )
        assertFalse(plugin.linkResolver.canHandle("https://example.invalid/post/sample-post/"))
    }

    @Test
    fun challengeResponseIsReportedAsForbidden() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/latest/", "Checking your browser", code = 403, headers = mapOf("Cf-Mitigated" to listOf("challenge")))
        }
        val plugin = CoserTvSitePlugin(http)
        val error = runCatching { plugin.feedSource.loadHome() }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden)
        assertTrue((error as SiteException.Forbidden).isChallenge)
    }

    private fun listing(postId: String) = """
        <html><body>
          <ul class="post-grid grid-4">
            <li class="post-card">
              <a href="/post/$postId/">
                <div class="cover">
                  <picture><img src="$CDN/thumbs/a/0/md.webp" alt=""></picture>
                  <span class="series-tag">sparkle</span>
                </div>
                <div class="card-text"><h3>Sample Post</h3>
                  <p class="card-meta"><span>100 views</span><span>2026/12/4</span></p></div>
              </a>
            </li>
          </ul>
          <nav class="pagination"><a class="page-num" href="?page=2">2</a><a class="page-num" href="?page=5">5</a></nav>
        </body></html>
    """.trimIndent()

    private fun detail(withGallery: Boolean): String {
        val gallery = if (withGallery) {
            """
            <script id="gallery-data" type="application/json">[
              {"full": "$CDN/thumbs/a/0/lg.webp", "thumb": "$CDN/thumbs/a/0/md.webp"},
              {"full": "$CDN/thumbs/a/1/lg.webp", "thumb": "$CDN/thumbs/a/1/md.webp"}
            ]</script>
            """.trimIndent()
        } else {
            ""
        }
        val videoStill = if (withGallery) "" else """<section class="media-section">
            <a class="video-choice" href="https://streamtape.com/e/demo"><img src="$CDN/thumbs/v/0/md.webp"></a>
          </section>""".trimIndent()
        return """
            <html><head><title>Sample Post &middot; coser.tv</title>
              <meta property="og:image" content="$CDN/thumbs/a/0/lg.webp"></head><body>
              <h1>Sample Post</h1>
              <ul class="tags">
                <li><a class="is-series" href="/series/honkai-star-rail/">Honkai: Star Rail</a></li>
                <li><a href="/tag/sparkle/">sparkle</a></li>
              </ul>
              $gallery
              $videoStill
            </body></html>
        """.trimIndent()
    }

    companion object {
        private const val BASE = "https://coser.tv"
        private const val CDN = "$BASE/cdn/cncos"
    }
}
