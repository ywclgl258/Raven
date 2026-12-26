package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoamGirlSitePluginTest {
    @Test
    fun archiveReadsLazyCoversAndFollowsSlashlessPagination() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", listing(POST), fromCache = true)
            stubHtml("$BASE/page/2", listing(NEXT_POST))
        }
        val plugin = FoamGirlSitePlugin(http)
        val home = plugin.feedSource.loadHome()
        val page = requireNotNull(home.primaryFeedPage)
        val item = page.items.single()

        assertEquals(SiteId.FOAMGIRL, item.siteId)
        assertEquals(MediaKind.PHOTO, item.kind)
        assertEquals(POST, item.id)
        assertEquals(POST_URL, item.url)
        assertEquals("Meadow & Sky", item.title)
        assertEquals(COVER, item.coverUrl)
        assertEquals(80, item.pageCount)
        assertTrue(home.fromCache)
        assertEquals(5, page.totalPages)
        assertEquals(2, page.nextPage)

        val nextLink = plugin.linkResolver.resolve("$BASE/page/2") as ResolvedLink.Feed
        assertEquals(page.nextPage, nextLink.request.page)
        val next = plugin.feedSource.loadFeed(nextLink.request)
        assertEquals(NEXT_POST, next.items.single().id)
        assertEquals(3, next.nextPage)
        assertEquals(listOf("$BASE/", "$BASE/page/2"), http.recordedRequests.map { it.url })
    }

    @Test
    fun galleryFlattensScopedWebpAndJpegAcrossContentPages() = runTest {
        val first = "$UPLOADS/2024/07/01/meadow.webp"
        val second = "$UPLOADS/2024/07/01/sky.WEBP"
        val third = "$UPLOADS/2024/07/01/river.jpeg"
        val http = FakeHttpClientAdapter().apply {
            stubHtml(
                POST_URL,
                gallery(
                    """
                    <p><a class="imageclick-imgbox" href="$first"><img src="$first"></a></p>
                    <p><a class="imageclick-imgbox" href="$second"><img src="$second"></a></p>
                    <p><img src="$UPLOADS/2024/07/01/unlinked.jpg"></p>
                    <p><a class="imageclick-imgbox" href="https://example.invalid/foreign.jpg?url=$first"><img src="$first"></a></p>
                    <p><a class="imageclick-imgbox" href="$COVER"><img src="$COVER"></a></p>
                    <div class="nav-links page_imges">
                      <span class="page-numbers current">1</span>
                      <a class="page-numbers" href="$SECOND_CONTENT_PAGE">2</a>
                      <a class="page-numbers prev" href="$SECOND_CONTENT_PAGE">Next</a>
                      <a class="page-numbers" href="https://example.invalid/${POST}_99.html">99</a>
                    </div>
                    """.trimIndent(),
                ),
            )
            stubHtml(SECOND_CONTENT_PAGE, gallery("""<p><a class="imageclick-imgbox" href="$third"><img src="$third"></a></p>"""))
        }
        val plugin = FoamGirlSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail(SECOND_CONTENT_PAGE)

        assertEquals(POST, detail.item.id)
        assertEquals(POST_URL, detail.item.url)
        assertEquals("Meadow & Sky", detail.item.title)
        assertEquals(first, detail.item.coverUrl)
        assertEquals(3, detail.pageCount)
        assertEquals(2, detail.previewPageSize)
        assertEquals(listOf(first, second, third), detail.pages.map { it.imageUrl })
        assertEquals(listOf(POST_URL, SECOND_CONTENT_PAGE), http.recordedRequests.map { it.url })

        val readerPage = detail.pages.last()
        assertEquals("$SECOND_CONTENT_PAGE#3-2-0", readerPage.pageUrl)
        val link = plugin.linkResolver.resolve(readerPage.pageUrl) as ResolvedLink.Gallery
        assertEquals(POST_URL, link.canonicalUrl)
        assertEquals(3, link.pageIndex)
        val freshPlugin = FoamGirlSitePlugin(http)
        assertEquals(readerPage, freshPlugin.gallerySource.resolvePageImage(readerPage.pageUrl))
        assertEquals(SECOND_CONTENT_PAGE, http.recordedRequests.last().url)
    }

    @Test
    fun galleryReadsUnwrappedContentLayout() = runTest {
        val first = "$UPLOADS/2025/09/11/first.jpg"
        val second = "$UPLOADS/2025/09/11/second.webp"
        val http = FakeHttpClientAdapter().apply {
            stubHtml(
                POST_URL,
                """
                <div class="s-article">
                  <h1>Meadow &amp; Sky</h1>
                  <div class="content"><div class="content_left" id="content">
                    <div class="resource-box"><p>89 photos</p></div>
                    <a class="imageclick-imgbox" href="$first"><img src="$first"></a>
                    <a class="imageclick-imgbox" href="$second"><img src="$second"></a>
                    <a class="imageclick-imgbox" href="$COVER"><img src="$COVER"></a>
                  </div></div>
                </div>
                """.trimIndent(),
            )
        }
        val plugin = FoamGirlSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail(POST_URL)

        assertEquals(2, detail.pageCount)
        assertEquals(listOf(first, second), detail.pages.map { it.imageUrl })
        assertEquals(first, detail.item.coverUrl)
    }

    @Test
    fun onlyObservedRoutesAreExposedAndCloudflareChallengeIsPreserved() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", "Checking your browser", code = 403, headers = mapOf("Cf-Mitigated" to listOf("challenge")))
        }
        val plugin = FoamGirlSitePlugin(http)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION))
        assertTrue(plugin.descriptor.networkProfile.useBrowserChallengeHtml)
        assertEquals(setOf(SearchScope.ALL), plugin.searchSource.supportedScopes)
        assertNull(plugin.directorySource)
        listOf("$BASE/?s=meadow", "$BASE/category/sample", "$BASE/not-a-post.html", COVER).forEach { url ->
            assertFalse(plugin.linkResolver.canHandle(url))
            assertNull(plugin.linkResolver.canonicalize(url))
        }
        val unsupported = runCatching { plugin.feedSource.loadFeed(FeedRequest(plugin.id, query = "meadow", scope = SearchScope.TAG)) }.exceptionOrNull()
        assertTrue(unsupported is SiteException.Unsupported)
        assertTrue(http.recordedRequests.isEmpty())

        val challenge = runCatching { plugin.feedSource.loadHome() }.exceptionOrNull() as SiteException.Forbidden
        assertTrue(challenge.isChallenge)
        assertEquals(SiteId.FOAMGIRL, challenge.siteId)
    }

    @Test
    fun categoryPaginationStaysInTheSelectedArchive() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = FoamGirlSitePlugin(http)
        val archive = "$BASE/japan"
        http.stubHtml(archive, listing(POST).replace("/page/2", "/japan/page/2"))
        http.stubHtml("$archive/page/2", listing(NEXT_POST))
        val request = FeedRequest(plugin.id, section = "japan")
        assertEquals(2, plugin.loadFeed(request).nextPage)
        assertEquals(NEXT_POST, plugin.loadFeed(request.copy(page = 2)).items.single().id)
        assertEquals("$archive/page/2", plugin.canonicalize("$archive/page/2/"))
        assertNull(plugin.canonicalize("$archive?post_type=post&s=word"))
        assertNull(plugin.canonicalize("$archive/other"))
    }

    @Test
    fun keywordPagingRetainsPostTypeAndIgnoresUnrelatedArchiveLinks() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = FoamGirlSitePlugin(http)
        val query = "?post_type=post&s=red+tree"
        val first = "$BASE/$query"
        val second = "$BASE/page/2$query"
        http.stubHtml(first, listing(POST).replace("page/2", "page/2$query"))
        http.stubHtml(second, listing(NEXT_POST))
        val request = FeedRequest(plugin.id, query = "red tree")
        val page = plugin.search(request)
        assertEquals(2, page.totalPages)
        assertEquals(2, page.nextPage)
        assertEquals(second, plugin.canonicalize("$BASE/page/2?s=red%20tree&post_type=post"))
        assertEquals(NEXT_POST, plugin.search(request.copy(page = 2)).items.single().id)
        val count = "<div class=filter-tag><div class=fl_list><span>A total of 10 articles were found</span></div></div>"
        http.stubHtml(first, count + listing(POST))
        assertEquals(POST, plugin.search(request).items.single().id)
        http.stubHtml(first, "<div class=filter-tag><div class=fl_list><span>A total of 0 articles were found</span></div></div>")
        assertTrue(plugin.search(request).items.isEmpty())
        http.stubHtml(first, listing(POST), finalUrl = "$BASE/")
        assertTrue(suspendRunCatching { plugin.search(request) }.exceptionOrNull() is SiteException.ParseError)
    }

    companion object {
        private const val BASE = "https://foamgirl.net"
        private const val UPLOADS = "https://cdn.foamgirl.net/wp-content/uploads"
        private const val COVER = "$UPLOADS/2026/11/30/meadow.webp!320x440"
        private const val POST = "1200001"
        private const val NEXT_POST = "1200002"
        private const val POST_URL = "$BASE/$POST.html"
        private const val SECOND_CONTENT_PAGE = "$BASE/${POST}_2.html"

        private fun listing(postId: String) = """
            <ul id="index_ajax_list">
              <li class="i_list cxudy-list-formatimage">
                <a class="thumb-srcbox" href="$BASE/$postId.html">
                  <figure><img class="waitpic" src="$UPLOADS/2022/05/placeholder.gif" data-original="$COVER" width="320" height="440"></figure>
                  <div class="postlist-imagenum"><span>80</span>P</div>
                </a>
                <div class="case_info"><a class="meta-title" href="$BASE/$postId.html">Meadow &amp; Sky</a></div>
              </li>
            </ul>
            <nav class="navigation pagination">
              <div class="nav-links">
                <a class="page-numbers" href="$BASE/page/2">2</a>
                <a class="page-numbers" href="$BASE/page/5">5</a>
                <a class="page-numbers" href="https://example.invalid/page/99">99</a>
              </div>
            </nav>
        """.trimIndent()

        private fun gallery(content: String) = """
            <div class="s-article">
              <div class="item_title"><h1>Meadow &amp; Sky</h1></div>
              <div id="image_div">$content</div>
            </div>
            <div class="s-ameta">
              <p><a class="imageclick-imgbox" href="$UPLOADS/2024/07/01/related.jpg"><img src="$COVER"></a></p>
            </div>
        """.trimIndent()
    }
}
