package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CosblaySitePluginTest {

    @Test
    fun feedReadsGeneratePressCardsAndCategoryPagination() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", listing("177140"), fromCache = true)
            stubHtml("$BASE/page/2/", listing("177138"))
            stubHtml("$BASE/category/cosplay/page/2/", listing("177136"))
        }
        val plugin = CosblaySitePlugin(http)
        assertNull(plugin.searchSource)
        assertEquals(MediaKind.PHOTO, plugin.descriptor.primaryKind)
        assertTrue(plugin.descriptor.matchesMediaHost("c1.cosblay.com"))

        val home = plugin.feedSource.loadHome()
        val page = requireNotNull(home.primaryFeedPage)
        val item = page.items.single()
        assertEquals(SiteId.COSBLAY, item.siteId)
        assertEquals("177140", item.id)
        assertEquals("$BASE/177140.html", item.url)
        assertEquals("Sample Post", item.title)
        assertEquals("$BASE/wp-content/uploads/2026/12/1.jpeg", item.coverUrl)
        assertEquals(2914, page.totalPages)
        assertEquals(2, page.nextPage)
        assertTrue(home.fromCache)

        assertEquals("$BASE/page/2/", plugin.engine.resolveFeedUrl(FeedRequest(SiteId.COSBLAY, page = 2)))
        assertEquals(
            "$BASE/category/cosplay/page/2/",
            plugin.engine.resolveFeedUrl(FeedRequest(SiteId.COSBLAY, category = "cosplay", page = 2)),
        )
        assertEquals(
            "177136",
            plugin.feedSource.loadFeed(FeedRequest(SiteId.COSBLAY, section = "cosplay", page = 2)).items.single().id,
        )
    }

    @Test
    fun galleryFollowsContentPagesAndResolvesLinks() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/177140.html", detailPageOne())
            stubHtml("$BASE/177140.html/2", detailPageTwo())
        }
        val plugin = CosblaySitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail("$BASE/177140.html/2")

        assertEquals("177140", detail.item.id)
        assertEquals("Sample Post", detail.item.title)
        assertEquals(3, detail.pageCount)
        assertEquals(listOf("1.webp", "2.webp", "3.webp"), detail.pages.map { it.imageUrl.substringAfterLast('/') })
        assertEquals("$BASE/177140.html#1-1-0", detail.pages[0].pageUrl)
        assertEquals("$BASE/177140.html/2#3-2-0", detail.pages[2].pageUrl)

        val coldPlugin = CosblaySitePlugin(http)
        assertEquals(
            detail.pages[2].imageUrl,
            coldPlugin.gallerySource.resolvePageImage(detail.pages[2].pageUrl).imageUrl,
        )

        assertEquals(
            ResolvedLink.Gallery(SiteId.COSBLAY, "177140", "$BASE/177140.html"),
            plugin.linkResolver.resolve("$BASE/177140.html/2"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.COSBLAY, section = "latest", page = 2)),
            plugin.linkResolver.resolve("$BASE/page/2"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.COSBLAY, category = "cosplay", page = 2)),
            plugin.linkResolver.resolve("$BASE/category/cosplay/page/2"),
        )
    }

    private fun listing(postId: String) = """
        <html><body>
          <div class="inside-article">
            <div class="post-image"><a href="$BASE/$postId.html">
              <img width="1200" height="800" class="attachment-full size-full wp-post-image"
                   src="$BASE/wp-content/uploads/2026/12/1.jpeg" /></a></div>
            <header class="entry-header"><h2 class="entry-title" itemprop="headline">
              <a href="$BASE/$postId.html" rel="bookmark">Sample Post</a></h2>
              <div class="entry-meta"><span class="posted-on">
                <time class="entry-date published" datetime="2026-12-05T07:03:32-04:00">December 5, 2026</time>
              </span></div>
            </header>
          </div>
          <nav class="pagination">
            <a class="page-numbers" href="$BASE/page/2">2</a>
            <a class="page-numbers" href="$BASE/page/2914">2914</a>
          </nav>
        </body></html>
    """.trimIndent()

    private fun detailPageOne() = """
        <html><head><title>Sample Post - CosBlay</title>
          <meta property="og:image" content="$CDN/2026/12/03/1.webp"></head><body>
          <h1>Sample Post</h1>
          <div class="entry-content">
            <div class="code-block">ad slot</div>
            <img class="wp-image-1" src="$CDN/2026/12/03/1.webp">
            <img class="wp-image-2" src="$CDN/2026/12/03/2.webp">
            <div class="page-links">Pages:
              <span class="post-page-numbers current" aria-current="page">1</span>
              <a href="$BASE/177140.html/2" class="post-page-numbers">2</a>
            </div>
          </div>
        </body></html>
    """.trimIndent()

    private fun detailPageTwo() = """
        <html><head><title>Sample Post - Page 2 - CosBlay</title></head><body>
          <h1>Sample Post</h1>
          <div class="entry-content">
            <img class="wp-image-3" src="$CDN/2026/12/03/3.webp">
            <div class="page-links">Pages:
              <a href="$BASE/177140.html" class="post-page-numbers">1</a>
              <span class="post-page-numbers current" aria-current="page">2</span>
            </div>
          </div>
        </body></html>
    """.trimIndent()

    companion object {
        private const val BASE = "https://cosblay.com"
        private const val CDN = "https://c1.cosblay.com/wp-content/uploads"
    }
}
