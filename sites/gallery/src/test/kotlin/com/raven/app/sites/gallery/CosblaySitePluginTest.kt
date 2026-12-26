package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CosblaySitePluginTest {
    @Test
    fun jsonRulesProjectNestedFieldsAndRestrictMedia() = runTest {
        val id = SiteId("jsonphoto")
        val config = """{"engine":"json-photo-v1","host":"photos.example","name":"Photos",
            "item":"data.posts","title":"label","link":"url","thumb":"cover.src","pager":"next",
            "container":"album.images","image":"src"}"""
        val http = FakeHttpClientAdapter().apply {
            stubHtml("https://photos.example/", """{"data":{"posts":[
                {"url":"/31.html","label":"Spring","cover":{"src":"/spring.jpg"}},
                {"url":"//foreign.example/2.html","label":"Other"}
            ]},"next":["/page/2/"]}""")
            stubHtml("https://photos.example/31.html", """{"label":"Spring","album":{"images":[
                {"src":"/spring.jpg"},{"src":"https://foreign.example/a.jpg"},{"src":"/spring.jpg"}
            ]}}""")
        }
        val plugin = rustPhotoRulePlugin(id, config.encodeToByteArray(), http)
        val item = requireNotNull(plugin.feedSource).loadFeed(FeedRequest(id)).items.single()
        assertEquals("Spring", item.title)
        assertEquals("https://photos.example/spring.jpg", item.coverUrl)
        val detail = requireNotNull(plugin.gallerySource).loadGalleryDetail(item.url)
        assertEquals("Spring", detail.item.title)
        assertEquals(listOf(item.coverUrl), detail.pages.map { it.imageUrl })
        assertTrue(http.recordedRequests.all { !it.allowCookies && !it.followRedirects })
        assertTrue(runCatching { rustPhotoRulePlugin(id, config.replace("data.posts", "data[*]").encodeToByteArray(), http) }.isFailure)
    }


    @Test
    fun signedRulesCanChangeFeedSelectorsOrAddAnIndependentPhotoSite() = runTest {
        val config = """{"engine":"wordpress-photo-v1","host":"photos.example","name":"Photo","item":"div.changed"}"""
        val id = SiteId("newphoto")
        val http = FakeHttpClientAdapter().apply {
            stubHtml("https://photos.example/", listing("177140").replace(BASE, "https://photos.example")
                .replace("inside-article", "changed"))
        }
        val plugin = photoRulePlugin(id, config.encodeToByteArray(), http)
        val item = requireNotNull(plugin.feedSource).loadFeed(FeedRequest(id)).items.single()
        assertEquals(id, item.siteId)
        assertEquals("177140", item.id)
        val patch = config.replace("photos.example", "cosblay.com")
        assertEquals(SiteId.COSBLAY, photoRulePlugin(SiteId.COSBLAY, patch.encodeToByteArray(), http).id)
        assertTrue(runCatching { photoRulePlugin(SiteId.IWARA, patch.encodeToByteArray(), http) }.isFailure)
        assertTrue(runCatching { photoRulePlugin(SiteId.COSBLAY, config.encodeToByteArray(), http) }.isFailure)
        assertTrue(runCatching { photoRulePlugin(id, config.replace("div.changed", ":matches(.*)").encodeToByteArray(), http) }.isFailure)
    }

    @Test
    fun ruleSitesRejectUnrelatedImageHostsAndDoNotShareCookies() = runTest {
        val id = SiteId("newphoto")
        val http = FakeHttpClientAdapter().apply {
            stubHtml("https://photos.example/1.html", """
                <h1>Sample</h1><div class="entry-content">
                <img src="https://unrelated.example/photos.example/bad.jpg">
                <img src="https://img.photos.example/images/ok.jpg"></div>
            """.trimIndent())
        }
        val config = """{"engine":"wordpress-photo-v1","host":"photos.example","name":"Photo"}"""
        val plugin = photoRulePlugin(id, config.encodeToByteArray(), http)
        val detail = requireNotNull(plugin.gallerySource).loadGalleryDetail("https://photos.example/1.html")
        assertEquals(listOf("https://img.photos.example/images/ok.jpg"), detail.pages.map { it.imageUrl })
        assertTrue(http.recordedRequests.all { !it.allowCookies && !it.followRedirects })
    }

    @Test
    fun ruleTemplatesRetainBuiltInSearchAndCanEnableWordPressSearch() = runTest {
        val http = FakeHttpClientAdapter()
        for (site in listOf(FourKhdSitePlugin(http), FourKupSitePlugin(http))) {
            val host = site.descriptor.defaultHost
            val rules = """{"engine":"wordpress-photo-v1","host":"$host","name":"Photo","item":"article"}"""
            val updated = photoRulePlugin(site.id, rules.encodeToByteArray(), http)
            assertEquals(site.descriptor, updated.descriptor)
            assertEquals(site.searchSource?.supportedScopes, updated.searchSource?.supportedScopes)
        }
        val id = SiteId("newphoto")
        val rules = """{"engine":"wordpress-photo-v1","host":"photos.example","name":"Photo","search":"s"}"""
        http.stubHtml("https://photos.example/?s=sample", listing("177140").replace(BASE, "https://photos.example"))
        val search = requireNotNull(photoRulePlugin(id, rules.encodeToByteArray(), http).searchSource)
        assertEquals("177140", search.search(FeedRequest(id, query = "sample")).items.single().id)
    }

    @Test
    fun feedReadsGeneratePressCardsAndCategoryPagination() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", listing("177140"), fromCache = true)
            stubHtml("$BASE/page/2/", listing("177138"))
            stubHtml("$BASE/category/cosplay/page/2/", listing("177136"))
        }
        val plugin = CosblaySitePlugin(http)
        assertEquals(setOf(SearchScope.ALL), requireNotNull(plugin.searchSource).supportedScopes)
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
    fun archiveAndPostPaginationStaySeparateAndUnsupportedSearchNeverSendsARequest() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = CosblaySitePlugin(http)
        assertEquals(4, plugin.descriptor.featuredSectionIds.size)
        assertTrue(plugin.linkResolver.resolve("$BASE/?s=test") is ResolvedLink.Feed)
        assertNull(plugin.linkResolver.resolve("$BASE/tag/test/"))
        val rejected = suspendRunCatching { plugin.feedSource.loadFeed(FeedRequest(plugin.id, query = "test", scope = SearchScope.TAG)) }
        assertTrue(rejected.exceptionOrNull() is SiteException.Unsupported)
        assertTrue(http.recordedRequests.isEmpty())
        val archive = "$BASE/category/cosplay/page/2/"
        val post = "$BASE/177140.html"
        http.stubHtml(archive, listing("177140"))
        http.stubHtml(post, detailPageOne())
        val item = plugin.feedSource.loadFeed(FeedRequest(plugin.id, section = "cosplay", page = 2)).items.single()
        val missing = suspendRunCatching { plugin.gallerySource.loadGalleryDetail(item.url) }
        assertTrue(missing.exceptionOrNull()?.message.orEmpty().contains("未加载完整"))
        http.stubHtml("$post/2", detailPageTwo())
        val detail = plugin.gallerySource.loadGalleryDetail(item.url)
        assertEquals(3, detail.pageCount)
        assertEquals(listOf(archive, post, "$post/2", post, "$post/2"), http.recordedRequests.map { it.url })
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

    @Test
    fun wordpressKeywordsUseServerResultsAndRejectRedirectedArchives() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = CosblaySitePlugin(http)
        val source = requireNotNull(plugin.searchSource)
        val query = FeedRequest(plugin.id, query = "red tree")
        val url = "$BASE/?s=red%20tree"
        http.stubHtml(url, listing("177140").replace("page/2", "page/2/?s=red+tree"))
        http.stubHtml("$BASE/page/2/?s=red%20tree", listing("177141"))
        assertEquals(2, source.search(query).nextPage)
        assertEquals("177141", source.search(query.copy(page = 2)).items.single().id)
        http.stubHtml(url, "<section class=no-results>Nothing Found</section>")
        assertTrue(source.search(query).items.isEmpty())
        http.stubHtml(url, listing("177140"), finalUrl = "$BASE/")
        assertTrue(suspendRunCatching { source.search(query) }.exceptionOrNull() is SiteException.ParseError)
    }

    companion object {
        private const val BASE = "https://cosblay.com"
        private const val CDN = "https://c1.cosblay.com/wp-content/uploads"
    }
}
