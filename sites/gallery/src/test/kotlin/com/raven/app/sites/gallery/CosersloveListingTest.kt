package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.sites.gallery.CosersloveTestFixtures.ALBUM
import com.raven.app.sites.gallery.CosersloveTestFixtures.BASE
import com.raven.app.sites.gallery.CosersloveTestFixtures.COVER
import com.raven.app.sites.gallery.CosersloveTestFixtures.LISTING
import com.raven.app.sites.gallery.CosersloveTestFixtures.SECOND_ALBUM
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CosersloveListingTest {

    @Test
    fun homeParsesGalleryCardsAndPaginationWithChallengeFriendlyRequests() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", LISTING, fromCache = true)
            stubHtml("$BASE/page/321", LISTING)
        }
        val plugin = CosersloveSitePlugin(http)
        assertEquals(SiteId.COSERSLOVE, plugin.id)
        assertEquals(SiteNetworkProfile.DEFAULT_MOBILE_UA, plugin.descriptor.networkProfile.userAgent)
        assertTrue(plugin.descriptor.networkProfile.useBrowserChallengeHtml)

        val home = plugin.feedSource.loadHome()
        val page = requireNotNull(home.primaryFeedPage)
        assertEquals(listOf(ALBUM, SECOND_ALBUM), page.items.map { it.id })
        assertEquals(page.items, home.heroItems)
        assertTrue(home.fromCache)
        assertEquals(321, page.totalPages)
        assertEquals(2, page.nextPage)
        assertTrue(page.hasMore)

        val meadow = page.items.first()
        assertEquals(plugin.id, meadow.siteId)
        assertEquals(MediaKind.PHOTO, meadow.kind)
        assertEquals("$BASE/album/$ALBUM", meadow.url)
        assertEquals("Meadow & Sky", meadow.title)
        assertEquals(COVER, meadow.coverUrl)
        assertEquals(0.75f, requireNotNull(meadow.coverAspectRatio), 0.001f)
        assertEquals("River Walk", page.items.last().title)
        assertEquals("", page.items.last().coverUrl)

        val lastPage = plugin.feedSource.loadFeed(FeedRequest(plugin.id, page = 321))
        assertEquals(321, lastPage.totalPages)
        assertFalse(lastPage.hasMore)
        assertNull(lastPage.nextPage)
        assertEquals(listOf("$BASE/", "$BASE/page/321"), http.recordedRequests.map { it.url })
        http.recordedRequests.forEach { request ->
            assertEquals(SiteHttpMethod.GET, request.method)
            assertEquals(SiteRequestKind.PAGE, request.kind)
            assertTrue(request.headers.isEmpty())
            assertEquals(RequestSessionScope.SITE, request.sessionScope)
            assertFalse(request.allowCookies)
            assertFalse(request.allowCache)
            assertFalse(request.allowRetry)
            assertTrue(request.followRedirects)
        }
    }

    @Test
    fun collectionRoutesAndLinkResolverSupportAllListingAndDirectoryUrls() = runTest {
        val paths = listOf(
            "/albums/with-video",
            "/category/landscape",
            "/tag/forest%20trail",
            "/coser/$ALBUM",
        )
        val http = FakeHttpClientAdapter().apply {
            paths.forEach { stubHtml(BASE + it, LISTING) }
        }
        val plugin = CosersloveSitePlugin(http)

        paths.forEach { path ->
            val href = BASE + path
            assertTrue(plugin.linkResolver.canHandle(href))
            assertEquals(href, plugin.linkResolver.canonicalize("$href/#top"))
            val link = plugin.linkResolver.resolve(href) as ResolvedLink.Feed
            val page = plugin.feedSource.loadFeed(link.request)
            assertEquals(2, page.items.size)
            assertFalse(page.hasMore)
        }
        assertEquals(paths.map { BASE + it }, http.recordedRequests.map { it.url })

        val galleryLink = plugin.linkResolver.resolve("$BASE/album/$ALBUM/#p=4") as ResolvedLink.Gallery
        assertEquals(SiteId.COSERSLOVE, galleryLink.siteId)
        assertEquals(ALBUM, galleryLink.id)
        assertEquals("$BASE/album/$ALBUM", galleryLink.canonicalUrl)
        assertEquals(4, galleryLink.pageIndex)
        assertEquals("$BASE/album/$ALBUM", plugin.linkResolver.canonicalize("$BASE/album/$ALBUM/?utm=1"))

        listOf("cosers", "categories", "tags").forEach { dir ->
            val resolved = plugin.linkResolver.resolve("$BASE/$dir/") as ResolvedLink.Directory
            assertEquals(SiteId.COSERSLOVE, resolved.siteId)
            assertEquals(dir, resolved.section)
            assertEquals("$BASE/$dir", resolved.canonicalUrl)
            assertEquals("$BASE/$dir", plugin.linkResolver.canonicalize("$BASE/$dir/"))
        }

        val searchLink = plugin.linkResolver.resolve("$BASE/search?q=meadow&page=2") as ResolvedLink.Feed
        assertEquals("meadow", searchLink.request.query)
        assertEquals(2, searchLink.request.page)

        assertNull(plugin.linkResolver.resolve("https://example.invalid/album/$ALBUM"))
        assertNull(plugin.linkResolver.resolve("http://coserslove.com/album/$ALBUM"))
        assertNull(plugin.linkResolver.resolve("$BASE/tag/forest%2Ftrail"))
        assertNull(plugin.linkResolver.resolve("$BASE/album/not-a-uuid"))
        assertNull(plugin.linkResolver.resolve("$BASE/search"))
        // `/games` is now the site's game index without album cards; it is no longer a listing route.
        assertNull(plugin.linkResolver.resolve("$BASE/games"))
        assertEquals(listOf("latest", "with-video", "cosers", "categories", "tags"), plugin.descriptor.sections.map { it.id })
    }

    @Test
    fun searchSupportsPaginationEmptyStateAndAuthorUuidRouting() = runTest {
        val coserId = "5e86d3b2-0903-4d0b-932e-8d39780ea8cc"
        val searchHtml = """
            <html><body><main>
              <div class="masonry-grid">
                <article class="masonry-item">
                  <a href="/album/$ALBUM">
                    <img src="$COVER" alt="Meadow Hit" />
                    <h3>Meadow Hit</h3>
                  </a>
                </article>
              </div>
              <nav aria-label="Pagination">
                <a href="/search?q=meadow&amp;page=2">2</a>
                <a href="/search?q=meadow&amp;page=5">5</a>
              </nav>
            </main></body></html>
        """.trimIndent()
        val emptySearchHtml = "<html><body><main><p>没有找到相关图集</p></main></body></html>"
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/search?q=meadow", searchHtml)
            stubHtml("$BASE/search?q=meadow&page=2", searchHtml)
            stubHtml("$BASE/search?q=nothing", emptySearchHtml)
            stubHtml("$BASE/coser/$coserId", LISTING)
        }
        val plugin = CosersloveSitePlugin(http)

        val p1 = plugin.searchSource.search(FeedRequest(plugin.id, query = "meadow"))
        assertEquals(listOf(ALBUM), p1.items.map { it.id })
        assertEquals(5, p1.totalPages)
        assertEquals(2, p1.nextPage)
        assertTrue(p1.hasMore)

        val p2 = plugin.searchSource.search(FeedRequest(plugin.id, query = "meadow", page = 2))
        assertEquals(3, p2.nextPage)

        val empty = plugin.searchSource.search(FeedRequest(plugin.id, query = "nothing"))
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)

        val blank = plugin.searchSource.search(FeedRequest(plugin.id, query = "   "))
        assertTrue(blank.items.isEmpty())

        val byCoser = plugin.searchSource.search(FeedRequest(plugin.id, query = coserId, scope = SearchScope.AUTHOR))
        assertEquals(2, byCoser.items.size)
        assertTrue(http.recordedRequests.any { it.url == "$BASE/coser/$coserId" })
    }

    @Test
    fun emptyGridAndChangedMarkupAreDistinguished() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", "<main><div class='masonry-grid'></div></main>")
            stubHtml("$BASE/page/2", "<main><p>Unexpected layout</p></main>")
        }
        val plugin = CosersloveSitePlugin(http)
        val empty = plugin.feedSource.loadFeed(FeedRequest(plugin.id))
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
        assertNull(empty.totalPages)

        val failure = runCatching { plugin.feedSource.loadFeed(FeedRequest(plugin.id, page = 2)) }.exceptionOrNull()
        assertTrue(failure is com.raven.app.core.model.SiteException.ParseError)
    }

    @Test
    fun publicListingCardsExtractCoserPhotoCountVideoBadgeAndAspectClass() = runTest {
        val coserId = "5e86d3b2-0903-4d0b-932e-8d39780ea8cc"
        val richHtml = """
            <!doctype html>
            <html><body><main><div class="masonry-grid">
              <article class="masonry-item group">
                <a href="/album/$ALBUM">
                  <div class="relative aspect-[3/4]">
                    <img src="$COVER" alt="Meadow Set" />
                    <div class="absolute top-2.5 right-2.5 group/video">
                      <svg></svg><span> 2 </span>
                    </div>
                    <div>
                      <h3>Meadow Set</h3>
                      <div>
                        <button type="button" onclick="event.stopPropagation(); window.location.href='/coser/$coserId'">@SampleCoser</button>
                        <div><span><svg></svg> 113 </span></div>
                      </div>
                    </div>
                  </div>
                </a>
              </article>
              <article class="masonry-item group">
                <a href="/album/$SECOND_ALBUM">
                  <div class="relative aspect-[3/4]">
                    <img src="https://img.coserslove.com/pic/$SECOND_ALBUM/${CosersloveTestFixtures.IMAGE}/md.avif" alt="Photo Only Set" />
                    <h3>Photo Only Set</h3>
                    <span><svg></svg> 34 </span>
                  </div>
                </a>
              </article>
            </div></main></body></html>
        """.trimIndent()
        val http = FakeHttpClientAdapter().apply { stubHtml("$BASE/", richHtml) }
        val plugin = CosersloveSitePlugin(http)
        val items = plugin.feedSource.loadFeed(FeedRequest(plugin.id)).items
        assertEquals(2, items.size)

        val first = items[0]
        assertEquals("SampleCoser", first.author?.name)
        assertEquals(coserId, first.author?.id)
        assertEquals("cosplayer", first.author?.role)
        assertEquals("$BASE/coser/$coserId", first.author?.url)
        assertEquals(113, first.pageCount)
        assertEquals("2", first.extra["videoCount"])
        assertEquals(0.75f, requireNotNull(first.coverAspectRatio), 0.001f)

        val second = items[1]
        assertNull(second.author)
        assertEquals(34, second.pageCount)
        assertTrue(second.extra.isEmpty())
        assertEquals(0.75f, requireNotNull(second.coverAspectRatio), 0.001f)
        assertNotNull(plugin.linkResolver.resolve("$BASE/album/$SECOND_ALBUM"))
    }
}
