package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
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

class SerialArchiveTest {
    private val hip = HipmhSitePlugin.BASE_URL
    private val guazi = GuazimanhuaSitePlugin.BASE_URL
    private val api = HipmhSitePlugin.API_BASE

    @Test
    fun baoziClassificationRetainsAllDimensionsWhileOldHotBloodBookmarksUseCurrentSlug() = runTest {
        val http = FakeHttpClientAdapter { request ->
            val json = """{"items":[{"comic_id":"forest","name":"Forest","region_name":"國漫","type_names":["熱血","冒險"]}]}"""
            FakeHttpClientAdapter.htmlResponse(request.url, json)
        }
        val plugin = BaozimhSitePlugin(http)
        val base = plugin.descriptor.baseUrl
        val resolver = plugin.linkResolver
        val combo = "$base/classify?type=mouxian&region=kr&state=pub&page=2"
        val req = (resolver.resolve(combo) as ResolvedLink.Feed).request
        val page = plugin.feedSource.loadFeed(req)
        val request = requireNotNull(ComicUrl.parse(http.recordedRequests.last().url))
        mapOf("region" to "kr", "type" to "mouxian", "state" to "pub", "page" to "2").forEach { (k, v) ->
            assertEquals(v, request.queryParameter(k))
        }
        assertEquals("國漫", page.items.single().extra["filter.地区"])
        assertEquals(listOf("rexie", "mouxian"), page.items.single().tags.map { it.url.substringAfter("type=") })
        assertEquals(25, plugin.descriptor.sections.count { it.groupTitle == "题材" })
        val old = (resolver.resolve("$base/classify?type=rexie") as ResolvedLink.Feed).request
        assertEquals("type_rexue", old.section)
        plugin.feedSource.loadFeed(FeedRequest(plugin.id, section = "type_rexue"))
        assertTrue("type=rexie&" in http.recordedRequests.last().url)
        assertNull(resolver.resolve("$base/classify?region=x"))
        assertNull(resolver.resolve("$base/classify?state=pub&state=serial"))
        val doc = Jsoup.parse("""<div class=tag-list><span class=tag>連載中</span><span class=tag>恋爱</span></div>""")
        val detail = plugin.parser.parseComicDetail(doc, "forest", plugin.descriptor.defaultHost)
        assertEquals("$base/classify?state=serial", detail.categories.single().url)
        assertEquals("$base/classify?type=lianai", detail.tags.single().url)
    }

    @Test
    fun emptyChapterNoticeIsNotAReadablePageOrAnUnknownLayout() = runTest {
        val http = FakeHttpClientAdapter { request ->
            val html = if (request.url.endsWith("/forest")) "<div class=empty_chapters_tips>缺少章节</div>" else ""
            FakeHttpClientAdapter.htmlResponse(request.url, "<h1 class=comics-detail__title>Forest</h1>$html")
        }
        val source = BaozimhSitePlugin(http).gallerySource
        val root = BaozimhSitePlugin.BASE_URL + "/comic/"
        val missing = source.loadGalleryDetail(root + "forest")
        assertEquals(0, missing.pageCount)
        assertTrue(missing.pages.isEmpty())
        assertEquals("true", missing.item.extra["chapterRestricted"])
        assertNull(missing.chaptersUrl)
        assertTrue(http.recordedRequests.none { "/chapter/" in it.url })
        val changed = suspendRunCatching { source.loadGalleryDetail(root + "changed") }
        assertTrue(changed.exceptionOrNull() is SiteException.ParseError)
    }

    @Test
    fun guaziRankOrderIsPreservedWithoutMixingInOtherRecommendations() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = GuazimanhuaSitePlugin(http)
        fun row(id: Int) = """<div class=mobile-rank-card>
            <a class=mobile-rank-cover href="/comic.php?id=$id"><img src="https://img.guazicdn.com/$id.jpg"></a>
            <h2><a href="/comic.php?id=$id">Book $id</a></h2><p>玄幻 / 奇幻</p></div>"""
        val list = row(11) + row(7) + row(11) + """<a href="/comic.php?id=2">Outside</a>"""
        val paths = listOf("", "?type=new", "?type=fav", "?type=sale", "?period=week", "?period=today", "?period=month")
        paths.forEach { path ->
            val url = "$guazi/top.php$path"
            http.onUrlText(url, list)
            assertEquals(url, plugin.linkResolver.canonicalize(url))
            val request = (plugin.linkResolver.resolve(url) as ResolvedLink.Feed).request
            assertTrue(plugin.feedSource.supportedSorts(request).isEmpty())
            val page = plugin.feedSource.loadFeed(request)
            assertFalse(page.hasMore)
            assertEquals(listOf("11", "7"), page.items.map { it.id })
            assertEquals(listOf("玄幻", "奇幻"), page.items.first().tags.map { it.label })
        }
        assertNull(plugin.linkResolver.resolve("$guazi/top.php?period=unknown"))
        assertNull(plugin.linkResolver.resolve("$guazi/top.php?period=week&type=sale"))
    }

    @Test
    fun guaziTopicLinksSupersedePlainGenresAndKeepNextPageScoped() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = GuazimanhuaSitePlugin(http)
        val doc = Jsoup.parse("""
            <script type="application/ld+json">{"@type":"CreativeWork","genre":"重生"}</script>
            <div class="cinema-info"><div class="meta">已完结 <a href="/category.php?tid=150">重生</a></div></div>
            <a href="https://other.invalid/category.php?tid=20">Outside</a>
        """, guazi)
        val meta = GuaziParser(plugin.descriptor).parseComicMetadata(doc)
        assertEquals("$guazi/category.php?is_end=1", meta.categories.single().url)
        val query = (plugin.linkResolver.resolve(meta.tags.single().url) as ResolvedLink.Feed).request
        assertEquals("tid_150", query.section)
        val card = """<div class="card"><a class=cover-wrap href="/comic.php?id=18">
            <img src="https://img.guazicdn.com/sample.jpg"><span class="score">9.2</span><span class="genre">连载</span></a>
            <h3><a href="/comic.php?id=18">Forest</a></h3><div class=meta>Alice · 奇幻 · 重生</div></div>"""
        val base = "$guazi/category.php?tid=150&sort=update&page="
        http.onUrlText("${base}1", card + """<a href="${base}2">Next</a>""")
        http.onUrlText("${base}2", card + """<a href="/category.php?tid=151&sort=update&page=3">Other</a>""")
        val page = plugin.feedSource.loadFeed(query)
        val item = page.items.single()
        assertEquals(2, page.nextPage)
        assertEquals("Forest", item.title)
        assertEquals("Alice", item.author?.name)
        assertEquals(4.6f, item.rating)
        assertEquals("连载", item.extra["status"])
        assertFalse(plugin.feedSource.loadFeed(query.copy(page = 2)).hasMore)
    }

    @Test
    fun hipAuthorAndTagNeverUseTitleSearchAndTagIdIsReadFromItsOwnLandingPage() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = HipmhSitePlugin(http)
        val author = "$hip/author/river"
        http.onUrlText(author, """
            <div><a class="manga-card-link" href="/works/first"><h3>First</h3><img src="/one.jpg"></a>
            <a class="manga-card-link" href="/works/second"><h3>Second</h3><img src="/two.jpg"></a>
            <a href="/works/sidebar">Sidebar</a><a href="/author/river?page=2">Next</a></div>""")
        val authorReq = (plugin.linkResolver.resolve(author) as ResolvedLink.Feed).request
        val books = plugin.searchSource.search(authorReq)
        assertEquals(listOf("First", "Second"), books.items.map { it.title })
        assertEquals(2, books.nextPage)
        for (kind in listOf("tag", "genre")) {
            val path = "$hip/$kind/river"
            http.onUrlText(path, """<div id="manga-list-container" data-$kind-id="108" data-page-title="River"></div>""")
            val req = (plugin.linkResolver.resolve(path) as ResolvedLink.Feed).request
            http.onUrlText("$api/v1/mangas?$kind=108&page=2&per_page=18", """
                {"data":{"page":2,"total_pages":4,"items":[{"mid":"m-213","title":"Forest","author_names":["Alice"],
                    "genres":["奇幻"],"stats":{"views":711,"likes":9}}]}}""")
            val result = plugin.searchSource.search(req.copy(page = 2))
            assertEquals("River", result.title)
            assertEquals(3, result.nextPage)
            val item = result.items.single()
            assertEquals("Alice", item.author?.name)
            assertEquals(711L, item.views)
            assertEquals(9L, item.likes)
        }
        assertFalse(http.recordedRequests.any { "/search" in it.url })
        assertNull(plugin.linkResolver.resolve("$hip/tag/a%2Fb"))
        val bad = "$hip/tag/bad"
        http.onUrlText(bad, """<div id="manga-list-container" data-tag-id="9"></div>""", finalUrl = "$hip/tag/other")
        val error = suspendRunCatching {
            plugin.searchSource.search(FeedRequest(SiteId.HIPMH, section = "tag", query = "bad"))
        }.exceptionOrNull()
        assertTrue(error is SiteException.ParseError)
    }
}
