package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wave B batch 4 gallery fixes: shared WordPress/gallery engine scope handling, empty-state
 * recognition, redirect tolerance, and the per-site search/pager regressions.
 */
class GalleryBatch4FixesTest {

    // ---- Shared engine: scoped cards, empty pages, pagination scope ----

    @Test
    fun cosplayteleEmptySearchIgnoresHeaderAndFooterSliderCards() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://cosplaytele.com"
        http.stubHtml(
            "$base/?s=nothing",
            """
            <!DOCTYPE html><html><head><title>Search - Cosplaytele</title></head><body>
              <header><div class="col post-item"><h5 class="post-title"><a href="$base/header-slider/">Header Slider</a></h5>
                <img class="wp-post-image" src="$base/wp-content/uploads/header.webp" /></div></header>
              <main><h1>Search Results</h1><div class="no-results">Nothing Found</div></main>
              <footer><div class="col post-item"><h5 class="post-title"><a href="$base/footer-slider/">Footer Slider</a></h5>
                <img class="wp-post-image" src="$base/wp-content/uploads/footer.webp" /></div></footer>
            </body></html>
            """.trimIndent(),
        )

        val page = CosplayteleSitePlugin(http).searchSource.search(FeedRequest(SiteId.COSPLAYTELE, query = "nothing"))

        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)
    }

    @Test
    fun everiaEmptySearchIgnoresSidebarCardsOutsideTheMainColumn() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://everia.club"
        http.stubHtml(
            "$base/?s=missing",
            """
            <!DOCTYPE html><html><body>
              <main id="main"><h1>Search Results</h1><p>Sorry, but nothing matched your search terms.</p></main>
              <aside id="sidebar"><div class="rt-holder">
                <a href="$base/2026/11/05/sidebar-noise/"><img class="rt-img-responsive" src="https://cdn.example.net/sidebar.webp" /></a>
                <h3 class="entry-title"><a href="$base/2026/11/05/sidebar-noise/">Sidebar Noise</a></h3>
              </div></aside>
            </body></html>
            """.trimIndent(),
        )

        val page = EveriaSitePlugin(http).searchSource.search(FeedRequest(SiteId.EVERIA, query = "missing"))

        assertTrue(page.items.isEmpty())
    }

    @Test
    fun fourKhdEmptySearchWithPassiveChallengeScriptIsValidEmptyNotForbidden() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://www.4khd.com"
        http.stubHtml(
            "$base/search/nothing%20here",
            """
            <!DOCTYPE html><html><head><title>Search - 4KHD</title>
              <script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script></head>
            <body><div class="wp-block-query-no-results">No posts were found.</div></body></html>
            """.trimIndent(),
        )

        val page = FourKhdSitePlugin(http).searchSource.search(FeedRequest(SiteId.FOURKHD, query = "nothing here"))

        assertTrue(page.items.isEmpty())
    }

    @Test
    fun totalPagesIgnorePageLinksThatBelongToOtherListings() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://everia.club"
        http.stubHtml(
            "$base/",
            """
            <!DOCTYPE html><html><body>
              <div class="rt-grid"><div class="rt-holder">
                <h3 class="entry-title"><a href="$base/2026/11/05/set/">Set One</a></h3>
                <img class="rt-img-responsive" src="https://cdn.example.net/set-one.webp" />
              </div></div>
              <div class="pagination">
                <a class="page-numbers" href="$base/tag/other/page/9/">9</a>
                <a class="page-numbers" href="$base/page/2/">2</a>
              </div>
            </body></html>
            """.trimIndent(),
        )

        val page = EveriaSitePlugin(http).feedSource.loadFeed(FeedRequest(SiteId.EVERIA))

        assertEquals(1, page.items.size)
        assertEquals(2, page.totalPages)
    }

    @Test
    fun slugsKeepDotsButRejectTraversalAndPathSeparators() {
        assertEquals("Vol.1", gallerySlug("Vol.1"))
        assertEquals("Dr.%20Stone", gallerySlug("Dr. Stone"))
        assertNull(gallerySlug("."))
        assertNull(gallerySlug(".."))
        assertNull(gallerySlug("a/b"))
        assertNull(gallerySlug("a?b"))
        assertEquals("dr-stone", archiveSlug("Dr. Stone"))
        assertEquals("vol.1", archiveSlug("Vol.1"))
        assertEquals("bunny-girl", archiveSlug("  Bunny   Girl  "))
    }

    // ---- Shared engine: TAG normalisation, redirect tolerance, 404 fallbacks ----

    @Test
    fun everiaTagRoutesNormaliseSlugsAndTolerateWordpressRedirects() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://everia.club"
        val plugin = EveriaSitePlugin(http)

        assertEquals(
            "$base/tag/bunny-girl/page/2/",
            plugin.engine.resolveFeedUrl(
                FeedRequest(SiteId.EVERIA, query = "  Bunny  Girl ", scope = SearchScope.TAG, page = 2),
            ),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.EVERIA, query = "Cosplay", scope = SearchScope.TAG, page = 3)),
            plugin.linkResolver.resolve("$base/tag/Cosplay/?paged=3"),
        )

        // WP lowercases tag slugs and drops trailing slashes on redirect: same listing, one page.
        http.stubHtml(
            "$base/tag/cosplay-girl/",
            """
            <!DOCTYPE html><html><body>
              <article class="post">
                <h3 class="entry-title"><a href="$base/2026/11/05/cosplay-girl/">Cosplay Girl [21P]</a></h3>
                <div class="thumbnail"><a class="thumbnail-link" href="$base/2026/11/05/cosplay-girl/">
                  <img src="https://cdn.example.net/girl.webp" /></a></div>
              </article>
            </body></html>
            """.trimIndent(),
            finalUrl = "$base/tag/Cosplay-Girl/",
        )

        val page = plugin.searchSource.search(
            FeedRequest(SiteId.EVERIA, query = "Cosplay Girl", scope = SearchScope.TAG),
        )
        assertEquals("cosplay-girl", page.items.single().id)
    }

    @Test
    fun fourKhdTagPaginationFormsResolveAndTag404FallsBackToKeywordSearch() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://www.4khd.com"
        val plugin = FourKhdSitePlugin(http)

        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.FOURKHD, query = "cosplay", scope = SearchScope.TAG, page = 2)),
            plugin.linkResolver.resolve("$base/tag/cosplay/page/2/"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.FOURKHD, query = "cosplay", scope = SearchScope.TAG, page = 2)),
            plugin.linkResolver.resolve("$base/tag/cosplay?query-3-page=2"),
        )

        http.stubHtml("$base/tag/unknown-tag?query-3-page=2", "gone", code = 404)
        http.stubHtml("$base/search/unknown%20tag", """<div class="wp-block-query-no-results">Nothing found</div>""")
        val fallback = plugin.searchSource.search(
            FeedRequest(SiteId.FOURKHD, query = "unknown tag", scope = SearchScope.TAG, page = 2),
        )
        assertTrue(fallback.items.isEmpty())
        assertEquals(
            listOf("$base/tag/unknown-tag?query-3-page=2", "$base/search/unknown%20tag"),
            http.recordedRequests.map { it.url },
        )

        http.stubHtml("$base/search/missing", "gone", code = 404)
        assertTrue(plugin.searchSource.search(FeedRequest(SiteId.FOURKHD, query = "missing")).items.isEmpty())
    }

    // ---- Per-site fixes ----

    @Test
    fun buonDuaHyphenatesTagSlugsAndFallsBackFromMissingTagToKeywordSearch() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://buondua.com"
        val plugin = BuonDuaSitePlugin(http)
        val resolver = requireNotNull(plugin.linkResolver)

        assertEquals(
            "$base/tag/blue-sky?start=20",
            resolver.canonicalize("$base/tag/blue-sky?start=20"),
        )
        http.stubHtml("$base/tag/blue-sky", "gone", code = 404)
        http.stubHtml(
            "$base/?search=blue+sky",
            """<div class="items-row"><h2><a href="$base/lake-124">Lake</a></h2></div>""",
        )

        val page = requireNotNull(plugin.searchSource)
            .search(FeedRequest(SiteId.BUONDUA, query = "blue sky", scope = SearchScope.TAG))

        assertEquals("Lake", page.items.single().title)
        assertEquals(
            listOf("$base/tag/blue-sky", "$base/?search=blue+sky"),
            http.recordedRequests.map { it.url },
        )
    }

    @Test
    fun pixiBbScopedSearchFallsBackToKeywordAndMissingKeywordIsEmpty() = runTest {
        val http = FakeHttpClientAdapter()
        val hub = "https://hub.pixibb.com"
        val photo = "https://cosplay.pixibb.com/forest/"
        val plugin = PixiBBSitePlugin(http)

        http.stubHtml("$hub/model/unknown-model/", "gone", code = 404)
        http.stubHtml(
            "$hub/?s=unknown+model",
            """
            <div class="featured__post-single"><div class="post-thumb">
              <img src="https://wpmedia001.pixibb.com/cover.jpg"></div>
              <h3 class="post-title"><a href="$photo">Forest</a></h3></div>
            """.trimIndent(),
        )
        val source = requireNotNull(plugin.searchSource)
        val page = source.search(FeedRequest(SiteId.PIXIBB, query = "unknown model", scope = SearchScope.AUTHOR))
        assertEquals(photo, page.items.single().url)

        http.stubHtml("$hub/?s=missing", "gone", code = 404)
        assertTrue(source.search(FeedRequest(SiteId.PIXIBB, query = "missing")).items.isEmpty())
    }

    @Test
    fun pixiBbDirectoryPastLastPageRedirectingToPageOneEndsPaging() = runTest {
        val http = FakeHttpClientAdapter()
        val hub = "https://hub.pixibb.com"
        val plugin = PixiBBSitePlugin(http)
        http.stubHtml("$hub/models/page/5/", "<html><body></body></html>", finalUrl = "$hub/models/")

        val directory = requireNotNull(plugin.directorySource)
        assertTrue(directory.loadDirectory("models", page = 5).isEmpty())
    }

    @Test
    fun coswivesPagerIsScopedAndSearchSortsStayNewest() = runTest {
        val doc = Jsoup.parse(
            """<html><body><div class="counters"><button>200</button></div>
            <div class="pager"><button>1</button><button>2</button><button>3</button></div></body></html>""",
        )
        assertEquals(3, CoswivesParsers.totalPages(doc))

        val http = FakeHttpClientAdapter()
        val plugin = CoswivesSitePlugin(http)
        assertEquals(listOf(FeedSort.NEWEST), plugin.supportedSorts(FeedRequest(SiteId.COSWIVES, query = "machi")))
        assertEquals(
            listOf(FeedSort.NEWEST),
            plugin.supportedSorts(FeedRequest(SiteId.COSWIVES, query = "bunny", scope = SearchScope.TAG)),
        )
        assertEquals(plugin.descriptor.feedSorts, plugin.supportedSorts(FeedRequest(SiteId.COSWIVES)))

        http.stubHtml("https://coswives.com/?q=missing", "gone", code = 404)
        assertTrue(plugin.searchSource.search(FeedRequest(SiteId.COSWIVES, query = "missing")).items.isEmpty())
    }

    @Test
    fun foamGirlAcceptsTrailingSlashArchivesExtraParamsAndBroaderEmptyMarkers() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://foamgirl.net"
        val plugin = FoamGirlSitePlugin(http)

        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.FOAMGIRL, section = "latest", page = 2)),
            plugin.linkResolver.resolve("$base/page/2/"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.FOAMGIRL, section = "latest", page = 1, query = "meadow")),
            plugin.linkResolver.resolve("$base/?post_type=post&s=meadow&utm_source=feed"),
        )

        http.stubHtml("$base/?post_type=post&s=meadow", "<html><body><p>Nothing found</p></body></html>")
        assertTrue(plugin.search(FeedRequest(SiteId.FOAMGIRL, query = "meadow")).items.isEmpty())
    }

    @Test
    fun xxCosplayEmptyArtistPageAndMissingDirectoryPageEndCleanly() = runTest {
        val http = FakeHttpClientAdapter()
        val origin = "https://xxcosplay.com"
        val plugin = XxCosplaySitePlugin(http)

        http.stubHtml("$origin/artists/luna", "<main><h1>Luna</h1><p>No albums yet</p></main>")
        val page = plugin.loadFeed(
            FeedRequest(SiteId.XXCOSPLAY, section = "artists", category = "luna", scope = SearchScope.AUTHOR),
        )
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)

        http.stubHtml("$origin/tags?page=5", "gone", code = 404)
        assertTrue(plugin.directorySource.loadDirectory("tags", page = 5).isEmpty())

        // A pager link with a trailing slash still belongs to the current search listing.
        http.stubHtml(
            "$origin/search?q=forest",
            """
            <main><h1>Forest</h1>
              <a class="break-inside-avoid" href="/albums/forest-light">
                <img src="https://media.xxcosplay.com/Fixture/0001.webp" width="600" height="800">
                <div><p>Luna</p><h3>Forest</h3></div>
              </a>
              <nav class="pagy series-nav"><a href="$origin/search/?q=forest&amp;page=2">2</a></nav>
            </main>
            """.trimIndent(),
        )
        val result = plugin.search(FeedRequest(SiteId.XXCOSPLAY, query = "forest"))
        assertEquals(2, result.totalPages)
        assertEquals("forest-light", result.items.single().id)
    }

    @Test
    fun galleryEpicRelatedFeedsFollowOnlyTheExactDirectoryMatchAndPageItsWorks() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://galleryepic.com/en"
        val feed = GalleryEpicSitePlugin(http).feedSource
        val directory = "$base/cosers/1?coserName=Sample"
        http.stubHtml(directory, """
            <a href="/en/coser/999/1"><h3>Sample Other</h3></a>
            <a href="/en/coser/42/1"><h3>SAMPLE · 2 Sets</h3></a>
            <a href="/en/coser/43/1"><h3>Sample</h3></a>
            <a href="/en/cosers/9?coserName=Sample">More</a>
        """.trimIndent())
        for (page in 1..2) {
            http.stubHtml("$base/coser/42/$page", """
                <a href="/en/cosplay/10$page"><img src="https://static.galleryepic.xyz/image/cover"/>
                  <div><h3>Album $page</h3></div></a>
                <a href="/en/coser/42/2">Next</a>
            """.trimIndent())
        }
        val author = FeedRequest(SiteId.GALLERYEPIC, query = "Sample", scope = SearchScope.AUTHOR)
        val first = feed.loadFeed(author)
        assertEquals("101", first.items.single().id)
        assertEquals(2, first.totalPages)
        val second = feed.loadFeed(author.copy(page = 2, scope = SearchScope.ALL))
        assertEquals("102", second.items.single().id)
        assertFalse(second.hasMore)
        assertEquals(listOf(directory, "$base/coser/42/1", directory, "$base/coser/42/2"), http.recordedRequests.map { it.url })
    }

    @Test
    fun galleryEpicRelatedQueriesRecognizeNoDataAndRejectUnexpectedLayoutsOrRedirects() = runTest {
        val http = FakeHttpClientAdapter()
        val feed = GalleryEpicSitePlugin(http).feedSource
        val query = FeedRequest(SiteId.GALLERYEPIC, query = "Sample")
        val directory = "https://galleryepic.com/en/cosers/1?coserName=Sample"
        http.stubHtml(directory, "<div>No data</div>")
        assertTrue(feed.loadFeed(query).items.isEmpty())
        http.stubHtml(directory, """<a href="/en/coser/99/1"><h3>Different</h3></a>""")
        assertTrue(feed.loadFeed(query).items.isEmpty())
        http.stubHtml(directory, "<div>Unexpected layout</div>")
        assertTrue(runCatching { feed.loadFeed(query) }.exceptionOrNull() is SiteException.ParseError)
        http.stubHtml(directory, "<div>No data</div>", finalUrl = "https://galleryepic.com/en/cosers/1")
        assertTrue(runCatching { feed.loadFeed(query) }.exceptionOrNull() is SiteException.ParseError)
        http.stubHtml(directory, "limited", code = 429)
        assertTrue(runCatching { feed.loadFeed(query) }.exceptionOrNull() is SiteException.RateLimited)
        assertEquals(List(5) { directory }, http.recordedRequests.map { it.url })
    }

    @Test
    fun galleryEpicCharacterNamesSearchTheCharactersDirectory() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://galleryepic.com"
        val plugin = GalleryEpicSitePlugin(http)
        http.stubHtml(
            "$base/en/characters/1",
            """
            <html><body><div class="grid">
              <a href="/en/character/31"><p>Atago<span> · 159 Sets</span></p></a>
              <a href="/en/character/32"><p>St. Louis<span> · 92 Sets</span></p></a>
            </div></body></html>
            """.trimIndent(),
        )

        val page = plugin.searchSource.search(
            FeedRequest(SiteId.GALLERYEPIC, query = "atago", scope = SearchScope.CHARACTER),
        )
        assertEquals(listOf("31"), page.items.map { it.id })
        assertEquals("true", page.items.single().extra["isDirectoryEntry"])

        // A name that matches nothing is an empty page, never a numeric-id ParseError.
        val none = plugin.searchSource.search(
            FeedRequest(SiteId.GALLERYEPIC, query = "zzz", scope = SearchScope.CHARACTER),
        )
        assertTrue(none.items.isEmpty())

        http.stubHtml("$base/en/characters/9", "not found", code = 404)
        assertTrue(plugin.directorySource.loadDirectory("characters", page = 9).isEmpty())
    }

    @Test
    fun fourKupFallsBackToMainArticleCardsWhenTheContainerClassChanges() = runTest {
        val http = FakeHttpClientAdapter()
        http.stubHtml(
            "https://4kup.net/",
            """
            <!DOCTYPE html><html><body><main>
              <article>
                <div class="post-thumbnail"><img src="https://blogger.googleusercontent.com/img/a/one.webp" width="605" height="462" /></div>
                <h2 class="entry-title"><a href="https://4kup.net/sample-set-one/">Sample Set One</a></h2>
              </article>
            </main></body></html>
            """.trimIndent(),
        )

        val page = FourKupSitePlugin(http).feedSource.loadFeed(FeedRequest(SiteId.FOURKUP))

        assertEquals("sample-set-one", page.items.single().id)
    }
}
