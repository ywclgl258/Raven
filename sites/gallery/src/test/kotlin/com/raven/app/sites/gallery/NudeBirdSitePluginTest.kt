package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NudeBirdSitePluginTest {
    @Test
    fun latestArchiveReadsScopedCardsAndNativePagination() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml(LATEST, latestListing(POST_URL), fromCache = true)
            stubHtml("${LATEST}page/2/", latestListing("/$UNICODE_SLUG/"))
            stubHtml("${LATEST}page/731/", latestListing(POST_URL))
        }
        val plugin = NudeBirdSitePlugin(http)
        val home = plugin.feedSource.loadHome()
        val page = requireNotNull(home.primaryFeedPage)
        val item = page.items.single()

        assertEquals(SiteId.NUDEBIRD, item.siteId)
        assertEquals(MediaKind.PHOTO, item.kind)
        assertEquals(POST, item.id)
        assertEquals(POST_URL, item.url)
        assertEquals("Meadow & Sky", item.title)
        assertEquals(COVER, item.coverUrl)
        assertTrue(home.fromCache)
        assertEquals(731, page.totalPages)
        assertEquals(2, page.nextPage)
        assertEquals(LATEST, plugin.linkResolver.canonicalize("$BASE/"))

        val nextLink = plugin.linkResolver.resolve("${LATEST}page/2/") as ResolvedLink.Feed
        assertEquals(page.nextPage, nextLink.request.page)
        assertEquals(UNICODE_SLUG, plugin.feedSource.loadFeed(nextLink.request).items.single().id)
        val last = plugin.feedSource.loadFeed(FeedRequest(plugin.id, page = 731))
        assertFalse(last.hasMore)
        assertEquals(listOf(LATEST, "${LATEST}page/2/", "${LATEST}page/731/"), http.recordedRequests.map { it.url })
    }

    @Test
    fun searchAndCategoryArchivesUseSiteWideLatestPostCards() = runTest {
        val searchUrl = "$BASE/?s=meadow%20%2B%20sky%20%26%20%E9%9B%AA"
        val categoryUrl = "$BASE/category/cosplay/page/2/"
        val http = FakeHttpClientAdapter().apply {
            stubHtml(searchUrl, "<main>${card("/$UNICODE_SLUG/")}</main>")
            stubHtml(categoryUrl, "<main>${card(POST_URL)}</main>")
        }
        val plugin = NudeBirdSitePlugin(http)
        val results = plugin.searchSource.search(FeedRequest(plugin.id, query = " meadow + sky & 雪 "))
        assertEquals("$BASE/$UNICODE_SLUG/", results.items.single().url)
        val searchLink = plugin.linkResolver.resolve(searchUrl) as ResolvedLink.Feed
        assertEquals("meadow + sky & 雪", searchLink.request.query)
        val categoryLink = plugin.linkResolver.resolve(categoryUrl) as ResolvedLink.Feed
        assertEquals("cosplay", categoryLink.request.category)
        assertEquals(2, categoryLink.request.page)
        assertEquals(POST, plugin.feedSource.loadFeed(FeedRequest(plugin.id, section = "cosplay", page = 2)).items.single().id)
        assertEquals(listOf(searchUrl, categoryUrl), http.recordedRequests.map { it.url })
    }

    @Test
    fun galleryReadsOnlyFullSizeSameHostArticleLinks() = runTest {
        val http = FakeHttpClientAdapter().apply { stubHtml(POST_URL, gallery()) }
        val plugin = NudeBirdSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail("$BASE/$POST?ref=fixture")

        assertEquals(POST_URL, detail.item.url)
        assertEquals("Meadow & Sky", detail.item.title)
        assertEquals(FIRST_IMAGE, detail.item.coverUrl)
        // Cover anchor + bare `<p><img>` are both kept; hidden/ad/related/sidebar/foreign are not.
        assertEquals(3, detail.pageCount)
        assertEquals(listOf(FIRST_IMAGE, SECOND_IMAGE, "$BASE$UPLOADS_PATH/unlinked.jpg"), detail.pages.map { it.imageUrl })
        assertTrue(detail.related.isEmpty())
        assertTrue(detail.embeddedVideos.isEmpty())
        assertEquals(listOf(POST_URL), http.recordedRequests.map { it.url })

        val second = detail.pages.last()
        assertEquals("$POST_URL#3-1-2", second.pageUrl)
        val link = plugin.linkResolver.resolve(second.pageUrl) as ResolvedLink.Gallery
        assertEquals(3, link.pageIndex)
        assertEquals(second, NudeBirdSitePlugin(http).gallerySource.resolvePageImage(second.pageUrl))
        val outOfRange = runCatching { plugin.gallerySource.loadGalleryPage(detail, 4) }.exceptionOrNull()
        assertTrue(outOfRange is SiteException.ParseError)
        assertEquals(listOf(POST_URL, POST_URL), http.recordedRequests.map { it.url })
    }

    @Test
    fun galleryDescribesReadablePhotosWhenTitleAdvertisesMore() = runTest {
        val imageUrls = (1..36).map { "$BASE$UPLOADS_PATH/photo-$it.jpg" }
        val links = imageUrls.toMutableList().apply { add(34, imageUrls.first()) }
        val http = FakeHttpClientAdapter().apply {
            stubHtml(
                POST_URL,
                """
                <article class="article">
                  <h1>Meadow &amp; Sky (125 photos)</h1>
                  <div class="entry-content"><div class="thecontent">
                    <p>${links.joinToString("<br>") { """<a href="$it"><img data-lazy-src="$COVER"></a>""" }}</p>
                  </div></div>
                </article>
                """.trimIndent(),
            )
        }
        val gallery = NudeBirdSitePlugin(http).gallerySource
        val detail = gallery.loadGalleryDetail(POST_URL)

        assertEquals("Meadow & Sky (125 photos)", detail.item.title)
        assertEquals(36, detail.item.pageCount)
        assertEquals(36, detail.pageCount)
        assertEquals(imageUrls, detail.pages.map { it.imageUrl })
        val lastPage = gallery.loadGalleryPage(detail, 36)
        assertEquals("$POST_URL#36-1-35", lastPage.pageUrl)
        assertEquals(imageUrls.last(), NudeBirdSitePlugin(http).gallerySource.resolvePageImage(lastPage.pageUrl).imageUrl)
        assertTrue(runCatching { gallery.loadGalleryPage(detail, 37) }.exceptionOrNull() is SiteException.ParseError)
        assertEquals("可浏览 36 张", detail.description)
    }

    @Test
    fun sameSiteWorkLinksRequireAValidSlugAndSharedErrorsPropagate() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml(LATEST, "Checking your browser", code = 403, headers = mapOf("Cf-Mitigated" to listOf("challenge")))
        }
        val plugin = NudeBirdSitePlugin(http)
        assertEquals(setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH), plugin.descriptor.capabilities)
        assertEquals(listOf("featured", "cosplay", "sexy", "lolita", "hot-sister"), plugin.descriptor.sections.drop(1).map { it.category })
        assertEquals(setOf(SearchScope.ALL), plugin.searchSource.supportedScopes)
        assertNull(plugin.directorySource)
        assertNull(plugin.videoSource)

        val unicode = plugin.linkResolver.resolve("$BASE/${UNICODE_SLUG.uppercase()}/?ref=fixture") as ResolvedLink.Gallery
        assertEquals(UNICODE_SLUG, unicode.id)
        assertEquals("$BASE/$UNICODE_SLUG/", unicode.canonicalUrl)
        listOf(
            "https://nudebird.biz.example.invalid/$POST/",
            "https://user@nudebird.biz/$POST/",
            "https://nudebird.biz:8443/$POST/",
            "$BASE/$POST%2fother/",
            "$BASE/%2e%2e/",
            "$BASE/$POST/2/",
            "$BASE/tag/sample/",
            FIRST_IMAGE,
        ).forEach { url ->
            assertFalse(plugin.linkResolver.canHandle(url))
            assertNull(plugin.linkResolver.canonicalize(url))
        }
        val invalidDetail = runCatching { plugin.gallerySource.loadGalleryDetail("$BASE/$POST%2fother/") }.exceptionOrNull()
        assertTrue(invalidDetail is SiteException.ParseError)
        assertTrue(http.recordedRequests.isEmpty())

        val challenge = runCatching { plugin.feedSource.loadHome() }.exceptionOrNull() as SiteException.Forbidden
        assertTrue(challenge.isChallenge)
        assertEquals(SiteId.NUDEBIRD, challenge.siteId)
        assertEquals(listOf(LATEST), http.recordedRequests.map { it.url })
    }

    companion object {
        private const val BASE = "https://nudebird.biz"
        private const val LATEST = "$BASE/latest-posts/"
        private const val POST = "meadow-and-sky"
        private const val POST_URL = "$BASE/$POST/"
        private const val UNICODE_SLUG = "%e5%b1%b1%e7%81%af"
        private const val UPLOADS_PATH = "/wp-content/uploads/2026/11"
        private const val COVER = "$BASE$UPLOADS_PATH/meadow-thumb.webp"
        private const val FIRST_IMAGE = "$BASE$UPLOADS_PATH/meadow.jpg"
        private const val SECOND_IMAGE = "$BASE$UPLOADS_PATH/sky.webp"

        private fun card(href: String) = """
            <article class="latestPost excerpt">
              <a href="$href"><img src="data:image/gif;base64," data-lazy-src="$COVER" width="320" height="240"></a>
              <h2 class="title front-view-title"><a href="$href">Meadow &amp; Sky</a></h2>
            </article>
        """.trimIndent()

        private fun latestListing(href: String) = """
            <main class="latest-posts custom-page-temp">
              ${card(href)}
              ${card("https://example.invalid/foreign/")}
              ${card(LATEST)}
              <nav>
                <a href="${LATEST}page/2/">2</a>
                <a href="/latest-posts/page/731/">731</a>
                <a href="https://example.invalid/latest-posts/page/999/">999</a>
              </nav>
            </main>
            <aside>${card("$BASE/recommended/")}</aside>
        """.trimIndent()

        private fun gallery() = """
            <title>Fixture site</title>
            <article class="article">
              <h1 class="title single-title entry-title">Meadow &amp; Sky</h1>
              <div class="entry-content"><div class="thecontent">
                <p><a href="$FIRST_IMAGE"><img data-lazy-src="$COVER"></a></p>
                <p><a href="$UPLOADS_PATH/sky.webp"><img src="$COVER"></a></p>
                <p><a class="hide_img remove_img" href="$BASE$UPLOADS_PATH/hidden.jpg">Hidden</a></p>
                <p><a class="web4t-af5-fancybox" href="$FIRST_IMAGE">Duplicate</a></p>
                <p><img src="$BASE$UPLOADS_PATH/unlinked.jpg"></p>
                <p><a class="web4t-af5-fancybox" href="https://example.invalid/foreign.jpg?source=$FIRST_IMAGE"><img src="$COVER"></a></p>
                <p><a class="web4t-af5-fancybox" href="$BASE/wp-content/themes/fixture/theme-photo.jpg">Theme</a></p>
                <p><a class="web4t-af5-fancybox" href="$BASE$UPLOADS_PATH/motion.mp4"><img src="$COVER"></a></p>
                <div class="adsbygoogle"><p><a class="web4t-af5-fancybox" href="$BASE$UPLOADS_PATH/promo.jpg">Promo</a></p></div>
                <div class="related-posts"><p><a class="web4t-af5-fancybox" href="$BASE$UPLOADS_PATH/other.jpg">Related</a></p></div>
                <iframe src="https://example.invalid/embed/fixture"></iframe>
                <div class="page-links"><a href="${POST_URL}2/">2</a></div>
              </div></div>
            </article>
            <aside><p><a class="web4t-af5-fancybox" href="$BASE$UPLOADS_PATH/sidebar.jpg">Sidebar</a></p></aside>
        """.trimIndent()
    }
}
