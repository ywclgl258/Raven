package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoswivesSitePluginTest {

    @Test
    fun collaboratorsKeepDistinctRealTagTargetsWithoutInventingProfiles() = runTest {
        val url = "$BASE/post/pair"
        val people = """<a class="post-hero-tag" href="/?tag=one">Alex</a>
            <a class="post-hero-tag" href="/?tag=two">Alex</a>
            <span class="post-hero-tag">River</span>
            <a class="post-hero-tag" href="https://foreign.example/?tag=other">External</a>"""
        val plugin = CoswivesSitePlugin(FakeHttpClientAdapter().apply { stubHtml(url, detail().replace("</h1>", "</h1>$people")) })
        val gallery = plugin.gallerySource.loadGalleryDetail(url)
        val targets = gallery.tags.filter { it.label == "Alex" }.map { (plugin.resolve(it.url) as ResolvedLink.Feed).request }
        assertEquals(listOf("one", "two"), targets.map { it.query })
        assertTrue(targets.all { it.scope == SearchScope.TAG })
        assertTrue(gallery.authors.any { it.name == "River" && it.url.isBlank() })
        assertFalse(gallery.tags.any { it.slug == "other" })
        assertEquals(listOf(1, 2).map { "$CDN/collections/sample-post/webp/$it.webp" }, gallery.pages.map { it.imageUrl })
    }

    @Test
    fun currentAndLegacyCollectionHostsAreSharedByCardsReaderAndNetworkProfile() = runTest {
        val current = "https://media.coswives.com"
        val url = "$BASE/post/sample-post"
        val plugin = CoswivesSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", listing("sample-post").replace(CDN, current))
            stubHtml(url, detail().replace("$CDN/collections/sample-post/webp/1", "$current/collections/sample-post/webp/1"))
        })
        assertEquals(setOf("media.coswives.com", "coswives-cdn.b-cdn.net"), plugin.descriptor.networkProfile.mediaDomains)
        val pages = plugin.gallerySource.loadGalleryDetail(url).pages
        assertEquals(listOf(current, CDN), pages.map { it.imageUrl.substringBefore("/collections/") })
        assertEquals(pages.first().imageUrl, plugin.feedSource.loadHome().heroItems.single().coverUrl)
        listOf("$current.example", "$current:8443", "http://media.coswives.com", "$current/unrelated").forEach { host ->
            assertTrue(CoswivesParsers.extractImages(Jsoup.parse(detail().replace(CDN, host))).isEmpty())
        }
    }

    @Test
    fun tagScopeSurvivesSelectionPaginationAndDeepLinkReopen() = runTest {
        val url = "$BASE/?tag=Bunny+Girl&page=2"
        val plugin = CoswivesSitePlugin(FakeHttpClientAdapter().apply { stubHtml(url, listing("tag-hit")) })
        val source = plugin.searchSource
        assertTrue(SearchScope.TAG in source.supportedScopes)
        val request = (plugin.resolve(url) as ResolvedLink.Feed).request
        assertEquals(SearchScope.TAG, request.scope)
        assertEquals(2, request.page)
        assertEquals("tag-hit", source.search(request).items.single().id)
    }

    @Test
    fun feedReadsGridCardsPagerAndSearchRoutes() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", listing("sample-post"), fromCache = true)
            stubHtml("$BASE/?page=2", listing("second-post"))
            stubHtml("$BASE/popular", listing("popular-post"))
            stubHtml("$BASE/?q=machi", listing("search-post"))
            stubHtml("$BASE/?q=nothing", "<html><body><h1>No results</h1></body></html>")
        }
        val plugin = CoswivesSitePlugin(http)
        val home = plugin.feedSource.loadHome()
        val page = requireNotNull(home.primaryFeedPage)

        val item = page.items.single()
        assertEquals(SiteId.COSWIVES, item.siteId)
        assertEquals("sample-post", item.id)
        assertEquals("$BASE/post/sample-post", item.url)
        assertEquals("Sample Post", item.title)
        assertEquals("$CDN/collections/sample-post/webp/1.webp", item.coverUrl)
        assertEquals("Machi", item.author?.name)
        assertEquals(setOf("Sinful", "Sample"), item.tags.map { it.label }.toSet())
        assertEquals(200, page.totalPages)
        assertEquals(2, page.nextPage)
        assertTrue(home.fromCache)

        assertEquals("$BASE/?page=2", plugin.resolveFeedUrl(FeedRequest(SiteId.COSWIVES, page = 2)))
        assertEquals("$BASE/popular", plugin.resolveFeedUrl(FeedRequest(SiteId.COSWIVES, section = "popular")))
        assertEquals(
            "$BASE/?q=machi&page=2",
            plugin.resolveFeedUrl(FeedRequest(SiteId.COSWIVES, query = "machi", page = 2)),
        )
        assertEquals(
            "$BASE/?tag=Bunny+Girl",
            plugin.resolveFeedUrl(
                FeedRequest(SiteId.COSWIVES, query = "Bunny Girl", scope = SearchScope.TAG),
            ),
        )
        assertNull(plugin.resolveFeedUrl(FeedRequest(SiteId.COSWIVES, category = "cosplay")))

        val search = plugin.searchSource.search(FeedRequest(SiteId.COSWIVES, query = "machi"))
        assertEquals("search-post", search.items.single().id)
        val empty = plugin.searchSource.search(FeedRequest(SiteId.COSWIVES, query = "nothing"))
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
    }

    @Test
    fun galleryReadsCompleteRscImagesArrayAndMetadata() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/post/sample-post", detail())
        }
        val plugin = CoswivesSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail("$BASE/post/sample-post?utm=1")

        assertEquals("sample-post", detail.item.id)
        assertEquals("Sample Post", detail.item.title)
        assertEquals(2, detail.pageCount)
        assertEquals("$CDN/collections/sample-post/webp/1.webp", detail.pages[0].imageUrl)
        assertEquals("$CDN/collections/sample-post/webp/2.webp", detail.pages[1].imageUrl)
        assertEquals("$BASE/post/sample-post#img-1", detail.pages[0].pageUrl)
        assertEquals("Machi", detail.authors.single().name)
        assertEquals("Cosplay", detail.tags.single().label)
        assertEquals("Sinful", detail.categories.single().label)

        val coldPlugin = CoswivesSitePlugin(http)
        val resolved = coldPlugin.gallerySource.resolvePageImage(detail.pages[1].pageUrl)
        assertEquals("$CDN/collections/sample-post/webp/2.webp", resolved.imageUrl)

        assertEquals(
            ResolvedLink.Gallery(SiteId.COSWIVES, "sample-post", "$BASE/post/sample-post"),
            plugin.linkResolver.resolve("$BASE/post/sample-post?utm=1"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.COSWIVES, section = "latest", page = 2)),
            plugin.linkResolver.resolve("$BASE/?page=2"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.COSWIVES, section = "popular", sort = FeedSort.POPULAR, page = 1)),
            plugin.linkResolver.resolve("$BASE/popular"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.COSWIVES, query = "machi", page = 1)),
            plugin.linkResolver.resolve("$BASE/?q=machi"),
        )
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.COSWIVES, query = "Bunny Girl", scope = SearchScope.TAG, page = 1)),
            plugin.linkResolver.resolve("$BASE/?tag=Bunny+Girl"),
        )
        assertFalse(plugin.linkResolver.canHandle("https://example.invalid/post/sample-post"))
    }

    private fun listing(postId: String) = """
        <html><body>
          <div class="post-grid post-grid-extended">
            <article class="post-card">
              <a class="card-thumb-link" href="/post/$postId">
                <img class="card-thumb-img" src="$CDN/collections/$postId/webp/1.webp" alt="Sample Post">
              </a>
              <div class="card-body">
                <a class="card-title" href="/post/$postId">Sample Post</a>
                <a class="post-card-cosplayer" title="Machi" href="/cosplayer/machi">Machi</a>
                <a href="/character/sample">Sample</a>
                <span class="card-tag">Sinful</span>
              </div>
            </article>
          </div>
          <div class="pager"><button>1</button><button>2</button><button>200</button></div>
        </body></html>
    """.trimIndent()

    private fun detail() = """
        <html><head><title>Sample Post (2P) | CosWives</title>
          <meta property="og:image" content="$CDN/collections/sample-post/webp/1.webp"></head><body>
          <h1>Sample Post</h1>
          <a class="post-hero-tag" href="/cosplayer/machi">Machi</a>
          <a class="post-hero-tag" href="/?tag=Cosplay">Cosplay</a>
          <span class="chip chip-purple">Sinful</span>
          <span class="chip chip-dark">49 Photo</span>
          <span class="chip chip-dark">73946 Views</span>
          <script>self.__next_f.push([1,"38:[\"$\",\"main\",null,{\"imagesArray\":[\"$CDN/collections/sample-post/webp/1.webp\",\"$CDN/collections/sample-post/webp/2.webp\"]}"])</script>
        </body></html>
    """.trimIndent()

    @Test
    fun linkedPeopleAndCharactersRetainDistinctProfilesOnCardsAndDetail() = runTest {
        val url = "$BASE/post/one"
        val http = FakeHttpClientAdapter()
        val plugin = CoswivesSitePlugin(http)
        val people = """<a class="post-hero-tag" href="/character/machi">Machi</a>
            <a class="post-hero-tag" href="/character/other/one">Bad</a>"""
        http.stubHtml(url, detail().replace("</h1>", "</h1>$people") + listing("two"))
        val detail = plugin.gallerySource.loadGalleryDetail(url)
        assertEquals("two", detail.related.single().id)
        assertEquals("$BASE/character/sample", detail.related.single().tags.single { it.namespace == "character" }.url)
        val targets = mapOf(detail.authors.single().url to SearchScope.AUTHOR, detail.characters.single().url to SearchScope.CHARACTER)
        assertEquals(2, targets.size)
        targets.forEach { (link, scope) ->
            val request = (plugin.resolve("$link?page=2") as ResolvedLink.Feed).request
            assertEquals(FeedRequest(plugin.id, query = "machi", page = 2, scope = scope), request)
            http.stubHtml("$link?page=2", listing(scope.name))
            assertEquals(scope.name, plugin.search(request).items.single().id)
            http.stubHtml("$link?page=2", listing("wrong"), finalUrl = "$BASE/?q=machi&page=2")
            assertTrue(suspendRunCatching { plugin.search(request) }.exceptionOrNull() is SiteException.ParseError)
        }
        listOf("character/a%2Fb", "cosplayer/..", "cosplayer/name?q=another", "?q=one&tag=two").forEach {
            assertNull(plugin.resolve("$BASE/$it"))
        }
    }

    companion object {
        private const val BASE = "https://coswives.com"
        private const val CDN = "https://coswives-cdn.b-cdn.net"
    }
}
