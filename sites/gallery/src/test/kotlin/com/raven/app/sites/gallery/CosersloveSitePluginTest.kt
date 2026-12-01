package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CosersloveSitePluginTest {
    @Test
    fun homeParsesGalleryCardsAndPaginationWithChallengeFriendlyRequests() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", LISTING, fromCache = true)
            stubHtml("$BASE/page/321", LISTING)
        }
        val plugin = CosersloveSitePlugin(http)
        assertEquals(SiteId.COSERSLOVE, plugin.id)
        assertEquals(SiteNetworkProfile.DEFAULT_MOBILE_UA, plugin.descriptor.networkProfile.userAgent)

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
            // Never hardcode User-Agent on request so SiteRequestHeaderInterceptor uses ChallengeSession UA.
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
            "/games",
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

        // Album detail link with optional #p=N fragment
        val galleryLink = plugin.linkResolver.resolve("$BASE/album/$ALBUM/#p=4") as ResolvedLink.Gallery
        assertEquals(SiteId.COSERSLOVE, galleryLink.siteId)
        assertEquals(ALBUM, galleryLink.id)
        assertEquals("$BASE/album/$ALBUM", galleryLink.canonicalUrl)
        assertEquals(4, galleryLink.pageIndex)
        assertEquals("$BASE/album/$ALBUM", plugin.linkResolver.canonicalize("$BASE/album/$ALBUM/?utm=1"))

        // Directory links
        listOf("cosers", "categories", "tags").forEach { dir ->
            val resolved = plugin.linkResolver.resolve("$BASE/$dir/") as ResolvedLink.Directory
            assertEquals(SiteId.COSERSLOVE, resolved.siteId)
            assertEquals(dir, resolved.section)
            assertEquals("$BASE/$dir", resolved.canonicalUrl)
            assertEquals("$BASE/$dir", plugin.linkResolver.canonicalize("$BASE/$dir/"))
        }

        // Search link
        val searchLink = plugin.linkResolver.resolve("$BASE/search?q=meadow&page=2") as ResolvedLink.Feed
        assertEquals("meadow", searchLink.request.query)
        assertEquals(2, searchLink.request.page)

        // Rejected invalid/foreign links
        assertNull(plugin.linkResolver.resolve("https://example.invalid/album/$ALBUM"))
        assertNull(plugin.linkResolver.resolve("http://coserslove.com/album/$ALBUM"))
        assertNull(plugin.linkResolver.resolve("$BASE/tag/forest%2Ftrail"))
        assertNull(plugin.linkResolver.resolve("$BASE/album/not-a-uuid"))
        assertNull(plugin.linkResolver.resolve("$BASE/search"))
    }

    @Test
    fun albumDetailExtractsImagesVariantsAstroPropsMetadataRelatedAndMultiPage() = runTest {
        val coserId = "5e86d3b2-0903-4d0b-932e-8d39780ea8cc"
        val img1 = "33333333-3333-4333-8333-333333333333"
        val img2 = "44444444-4444-4444-8444-444444444444"
        val img3 = "55555555-5555-4555-8555-555555555555"
        val img4 = "66666666-6666-4666-8666-666666666666"
        val img5 = "77777777-7777-4777-8777-777777777777"
        val page1Html = """
            <!doctype html>
            <html>
            <head>
              <title>Starlight Photobook - CosersLove</title>
              <meta name="description" content="Sample Astro album description" />
              <meta property="og:image" content="https://img.coserslove.com/pic/$ALBUM/$img1/md.avif" />
            </head>
            <body>
              <header><nav><a href="/tag/nav-noise">Nav Noise</a></nav></header>
              <main>
                <h1>Starlight Photobook</h1>
                <time datetime="2026-11-28T10:00:00Z">2026-11-28</time>
                <a href="/coser/$coserId">@LunaCoser</a>
                <a href="/category/anime">Anime</a>
                <a href="/tag/starlight">#Starlight</a>
                <a href="/tag/maid%20outfit">#Maid Outfit</a>
                <div class="album-photos">
                  <a href="https://img.coserslove.com/pic/$ALBUM/$img1/orig.avif">
                    <img src="https://img.coserslove.com/pic/$ALBUM/$img1/md.avif"
                         srcset="https://img.coserslove.com/pic/$ALBUM/$img1/md.avif 600w, https://img.coserslove.com/pic/$ALBUM/$img1/lg.avif 1600w" />
                  </a>
                  <img src="https://img.coserslove.com/pic/$ALBUM/$img2/md.avif" />
                </div>
                <astro-island props="{&quot;images&quot;:[&quot;https://img.coserslove.com/pic/$ALBUM/$img2/lg.avif&quot;,&quot;https://img.coserslove.com/pic/$ALBUM/$img3/md.avif&quot;]}"></astro-island>
                <nav aria-label="Pagination">
                  <a href="/album/$ALBUM/page/2">2</a>
                </nav>
                <section>
                  <h2>相关推荐</h2>
                  <div class="masonry-grid">
                    <article class="masonry-item">
                      <a href="/album/$SECOND_ALBUM">
                        <img src="https://img.coserslove.com/pic/$SECOND_ALBUM/$img4/md.avif" alt="Related Set" />
                        <h3>Related Set</h3>
                      </a>
                    </article>
                  </div>
                </section>
              </main>
            </body>
            </html>
        """.trimIndent()
        val page2Html = """
            <!doctype html>
            <html><body><main>
              <img src="https://img.coserslove.com/pic/$ALBUM/$img4/lg.avif" />
              <nav aria-label="Pagination"><a href="/album/$ALBUM?page=3">Next</a></nav>
            </main></body></html>
        """.trimIndent()

        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/album/$ALBUM", page1Html)
            stubHtml("$BASE/album/$ALBUM/page/2", page2Html)
            stubHtml(
                "$BASE/album/$ALBUM?page=3",
                """<main><img src="https://img.coserslove.com/pic/$ALBUM/$img5/lg.avif" />
                   <nav aria-label="Pagination"><a href="/album/$ALBUM?page=2">Previous</a></nav></main>""",
            )
        }
        val plugin = CosersloveSitePlugin(http)
        assertEquals(AuthMode.None, plugin.authProvider.mode)
        assertTrue(SiteCapability.CHALLENGE_VERIFICATION in plugin.descriptor.capabilities)
        assertTrue(SiteCapability.SEARCH in plugin.descriptor.capabilities)
        assertTrue(SiteCapability.DIRECTORY in plugin.descriptor.capabilities)
        assertTrue(SiteCapability.ORIGINAL_IMAGES in plugin.descriptor.capabilities)

        val detail = plugin.gallerySource.loadGalleryDetail("$BASE/album/$ALBUM/")
        assertEquals(ALBUM, detail.item.id)
        assertEquals("Starlight Photobook", detail.item.title)
        assertEquals("2026-11-28", detail.item.dateLabel)
        assertEquals("Sample Astro album description", detail.description)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img1/md.avif", detail.item.coverUrl)
        assertEquals(listOf("LunaCoser"), detail.authors.map { it.name })
        assertEquals(listOf("Anime"), detail.categories.map { it.label })
        assertEquals(listOf("starlight", "maid outfit"), detail.tags.map { it.slug })
        assertEquals(listOf(SECOND_ALBUM), detail.related.map { it.id })

        assertEquals(5, detail.pageCount)
        assertEquals(5, detail.pages.size)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img1/lg.avif", detail.pages[0].imageUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img1/md.avif", detail.pages[0].thumbUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img1/orig.avif", detail.pages[0].originalImageUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img2/lg.avif", detail.pages[1].imageUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img2/md.avif", detail.pages[1].thumbUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img3/md.avif", detail.pages[2].imageUrl)
        assertNull(detail.pages[2].originalImageUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img4/lg.avif", detail.pages[3].imageUrl)
        assertEquals("$BASE/album/$ALBUM#p=4", detail.pages[3].pageUrl)
        assertEquals("https://img.coserslove.com/pic/$ALBUM/$img5/lg.avif", detail.pages[4].imageUrl)

        // Cached resolvePageImage does not re-fetch; forceReload does
        assertEquals(3, http.recordedRequests.size)
        val cachedPage = plugin.gallerySource.resolvePageImage("$BASE/album/$ALBUM#p=2")
        assertEquals(2, cachedPage.index)
        assertEquals(3, http.recordedRequests.size)
        val reloadedPage = plugin.gallerySource.loadGalleryPage(detail, pageIndex = 1, forceReload = true)
        assertEquals(1, reloadedPage.index)
        assertEquals(6, http.recordedRequests.size)
    }

    @Test
    fun albumDetailRejectsEmptyOrChangedMarkupAndSurfacesChallenges() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/album/$ALBUM", "<main><h1>No Photos Here</h1></main>")
            stubHtml(
                "$BASE/album/$SECOND_ALBUM",
                "Checking your browser",
                code = 403,
                headers = mapOf("Cf-Mitigated" to listOf("challenge")),
            )
        }
        val plugin = CosersloveSitePlugin(http)
        assertTrue(runCatching { plugin.gallerySource.loadGalleryDetail("$BASE/album/$ALBUM") }.exceptionOrNull() is SiteException.ParseError)
        val challenge = runCatching { plugin.gallerySource.loadGalleryDetail("$BASE/album/$SECOND_ALBUM") }
            .exceptionOrNull() as SiteException.Forbidden
        assertTrue(challenge.isChallenge)
        assertEquals(SiteId.COSERSLOVE, challenge.siteId)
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
    fun directoryParsesCosersCategoriesTagsAndFiltersByQuery() = runTest {
        val coserId = "5e86d3b2-0903-4d0b-932e-8d39780ea8cc"
        val cosersHtml = """
            <html><body>
              <header><a href="/coser/99999999-9999-4999-8999-999999999999">Nav Ignored</a></header>
              <main>
                <a href="/coser/$coserId">
                  <img src="https://img.coserslove.com/avatar/$coserId.avif" />
                  <h3>@Luna</h3>
                  <span>42</span>
                </a>
              </main>
            </body></html>
        """.trimIndent()
        val categoriesHtml = """
            <html><body><main>
              <a href="/category/genshin"><h3>原神</h3><span>128</span></a>
              <a href="/category/star-rail"><h3>星穹铁道</h3><span>95</span></a>
            </main></body></html>
        """.trimIndent()
        val tagsHtml = """
            <html><body><main>
              <a href="/tag/maid">#女仆 <span>64</span></a>
              <a href="/tag/jk">#JK <span>112</span></a>
            </main></body></html>
        """.trimIndent()

        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/cosers", cosersHtml)
            stubHtml("$BASE/categories", categoriesHtml)
            stubHtml("$BASE/tags", tagsHtml)
        }
        val plugin = CosersloveSitePlugin(http)
        assertEquals(listOf("cosers", "categories", "tags"), plugin.directorySource.directorySections().map { it.id })

        val cosers = plugin.directorySource.loadDirectory("cosers")
        assertEquals(1, cosers.size)
        assertEquals(coserId, cosers[0].id)
        assertEquals("Luna", cosers[0].title)
        assertEquals(42, cosers[0].itemCount)
        assertEquals(SearchScope.AUTHOR, cosers[0].kind)
        assertEquals("https://img.coserslove.com/avatar/$coserId.avif", cosers[0].coverUrl)

        val categories = plugin.directorySource.loadDirectory("categories", query = "星穹")
        assertEquals(1, categories.size)
        assertEquals("star-rail", categories[0].id)
        assertEquals(95, categories[0].itemCount)

        val tags = plugin.directorySource.loadDirectory("tags")
        assertEquals(listOf("maid", "jk"), tags.map { it.id })
        assertEquals(listOf("女仆", "JK"), tags.map { it.title })
        assertEquals(SearchScope.TAG, tags[0].kind)

        assertTrue(runCatching { plugin.directorySource.loadDirectory("unknown") }.exceptionOrNull() is SiteException.Unsupported)
    }

    @Test
    fun challengesAndPlainForbiddenResponsesStopAfterOneRequestEach() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", "Synthetic block page", code = 403, headers = mapOf("Cf-Mitigated" to listOf("challenge")))
            stubHtml("$BASE/page/2", "<title>Just a moment</title><p>Checking your browser</p>")
            stubHtml("$BASE/page/3", "Access denied", code = 403)
            stubHtml("$BASE/page/4", "Synthetic challenge", code = 503, headers = mapOf("Cf-Mitigated" to listOf("challenge")))
        }
        val plugin = CosersloveSitePlugin(http)
        val expectedChallenges = listOf(true, true, false, true)
        expectedChallenges.forEachIndexed { index, challenged ->
            val request = FeedRequest(plugin.id, page = index + 1)
            val failure = runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull() as SiteException.Forbidden
            assertEquals(plugin.id, failure.siteId)
            assertEquals(challenged, failure.isChallenge)
        }
        assertEquals(4, http.recordedRequests.size)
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
        assertTrue(failure is SiteException.ParseError)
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
                    <img src="https://img.coserslove.com/pic/$SECOND_ALBUM/$IMAGE/md.avif" alt="Photo Only Set" />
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

    companion object {
        private const val BASE = "https://coserslove.com"
        private const val ALBUM = "11111111-1111-4111-8111-111111111111"
        private const val SECOND_ALBUM = "22222222-2222-4222-8222-222222222222"
        private const val IMAGE = "33333333-3333-4333-8333-333333333333"
        private const val COVER = "https://img.coserslove.com/pic/$ALBUM/$IMAGE/md.avif"

        private val LISTING = """
            <!doctype html>
            <html><head><title>Sample landscape galleries</title></head><body>
              <main>
                <div class="masonry-grid">
                  <article class="masonry-item">
                    <a href="/album/$ALBUM?ref=sample">
                      <img src="$COVER" alt="Meadow thumbnail" width="600" height="800">
                      <h3>Meadow &amp; Sky</h3>
                    </a>
                  </article>
                  <article class="masonry-item">
                    <a href="/album/$SECOND_ALBUM">
                      <img src="$COVER" alt="River Walk">
                    </a>
                  </article>
                  <article class="masonry-item">
                    <a href="/album/$ALBUM"><h3>Duplicate card</h3></a>
                  </article>
                  <article class="masonry-item">
                    <a href="/album/bad-id"><h3>Invalid album ID</h3></a>
                  </article>
                </div>
                <nav aria-label="Pagination">
                  <a href="/page/2">Next</a>
                  <a href="$BASE/page/321">Last</a>
                  <a href="https://example.invalid/page/900">Another site</a>
                  <a href="/tag/forest/page/999">Another listing</a>
                </nav>
              </main>
              <nav><a href="/page/1000">Outside the pagination navigation</a></nav>
            </body></html>
        """.trimIndent()
    }
}
