package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CosersloveSitePluginTest {
    @Test
    fun homeParsesGalleryCardsAndPagination() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", LISTING, fromCache = true)
            stubHtml("$BASE/page/321", LISTING)
        }
        val plugin = CosersloveSitePlugin(http)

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
            assertEquals(mapOf("User-Agent" to SiteNetworkProfile.RAVEN_API_UA), request.headers)
            assertEquals(RequestSessionScope.SITE, request.sessionScope)
            assertFalse(request.allowCookies)
            assertFalse(request.allowRetry)
            assertFalse(request.followRedirects)
        }
    }

    @Test
    fun knownCollectionLinksRequestOnlyVerifiedPaths() = runTest {
        val paths = listOf("/games", "/category/landscape", "/tag/forest%20trail", "/coser/$ALBUM")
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
    }

    @Test
    fun unverifiedCapabilitiesAndKnownChallengedRoutesStayUnavailable() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = CosersloveSitePlugin(http)
        assertEquals(AuthMode.None, plugin.authProvider.mode)
        assertEquals(
            setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.CHALLENGE_VERIFICATION),
            plugin.descriptor.capabilities,
        )
        assertNull(plugin.gallerySource)
        assertNull(plugin.searchSource)
        assertNull(plugin.directorySource)
        assertNull(plugin.videoSource)

        val unavailablePaths = listOf("/album/$ALBUM", "/search?q=meadow", "/cosers", "/categories", "/tags", "/albums/with-video")
        unavailablePaths.forEach { assertNull(plugin.linkResolver.resolve(BASE + it)) }
        assertNull(plugin.linkResolver.resolve("https://example.invalid/page/2"))
        assertNull(plugin.linkResolver.resolve("$BASE/tag/forest%2Ftrail"))

        val unsupportedRequests = listOf(
            FeedRequest(plugin.id, query = "meadow"),
            FeedRequest(plugin.id, section = "with-video"),
            FeedRequest(plugin.id, section = "games", page = 2),
        )
        unsupportedRequests.forEach { request ->
            assertTrue(runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull() is SiteException.Unsupported)
        }
        assertTrue(http.recordedRequests.isEmpty())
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
