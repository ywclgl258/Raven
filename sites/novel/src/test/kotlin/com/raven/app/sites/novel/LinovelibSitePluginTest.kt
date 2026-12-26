package com.raven.app.sites.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinovelibSitePluginTest {

    private class StubHttp : HttpClientAdapter {
        private val responses = LinkedHashMap<String, String>()
        fun stub(url: String, html: String) {
            responses[url] = html
        }

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            val html = responses[request.url]
                ?: error("Unexpected request: ${request.url}")
            return SiteHttpResponse(
                code = 200,
                finalUrl = request.url,
                body = html.toByteArray(),
            )
        }
    }

    @Test
    fun homeSupportsPagingAndSkipsUnavailableOptionalRankings() = runTest {
        val http = StubHttp()
        fun card(id: Int) = """<div class="rank_d_list">
            <div class="rank_d_b_name"><a href="/novel/$id.html">书 $id</a></div>
            <div class="rank_d_b_cate"><a>作者</a><a>测试文库</a><a>完结</a></div></div>"""
        val base = "https://www.linovelib.com"
        http.stub("$base/top/lastupdate/1.html", (1..20).joinToString("") { card(it) })
        http.stub("$base/top/monthvisit/1.html", card(21))
        http.stub("$base/topfull/allvisit/1.html", card(22))
        val home = LinovelibSitePlugin(http).feedSource.loadHome()
        assertEquals(listOf("monthvisit", "full"), home.sections.map { it.seeAllRequest?.section })
        assertTrue(home.sections.first().isRanked)
        assertEquals(2, home.primaryFeedPage?.nextPage)
        assertEquals("lastupdate", home.primaryFeedRequest?.section)
        val book = home.heroItems.single()
        assertEquals("21", book.id)
        assertEquals("测试文库", book.extra["filter.文库"])
        assertEquals("已完结", book.extra["status"])
    }

    @Test
    fun switchingRankingsKeepsLegacyAllVisitRequestsOnTheActualMonthlyList() = runTest {
        val http = StubHttp()
        fun rank(path: String, bookId: Int) {
            http.stub(
                "https://www.linovelib.com/$path.html",
                """<div class="rank_d_list"><div class="rank_d_b_name"><a href="/novel/$bookId.html">书 $bookId</a></div></div>""",
            )
        }
        rank("top/weekvisit/2", 12)
        rank("top/monthvisit/1", 21)
        rank("top/monthvisit/2", 22)
        rank("top/weekvote/1", 11)
        rank("top/postdate/1", 31)
        rank("topfull/allvisit/1", 41)
        val plugin = LinovelibSitePlugin(http)
        assertNull(plugin.searchSource)
        if (RustParsers.available) {
            val request = FeedRequest(SiteId.LINOVELIB, section = "allvisit", sort = FeedSort.VIEWS_MONTH, page = 2)
            assertEquals("/top/monthvisit/2.html", requireNotNull(plugin.nativeTopRequest(request)).path)
        }
        suspend fun book(section: String, sort: FeedSort, page: Int = 1) =
            plugin.feedSource.loadFeed(FeedRequest(SiteId.LINOVELIB, section = section, sort = sort, page = page))
        assertEquals("22", book("allvisit", FeedSort.DEFAULT, 2).items.single().id)
        assertEquals("21", book("allvisit", FeedSort.VIEWS_MONTH).items.single().id)
        assertEquals("22", book("allvisit", FeedSort.VIEWS_MONTH, 2).items.single().id)
        assertEquals("21", book("monthvisit", FeedSort.VIEWS).items.single().id)
        assertEquals("12", book("monthvisit", FeedSort.VIEWS_WEEK, 2).items.single().id)
        assertEquals("11", book("weekvote", FeedSort.NEWEST).items.single().id)
        assertEquals("31", book("postdate", FeedSort.NEWEST).items.single().id)
        assertEquals("完结精选", book("full", FeedSort.DEFAULT).title)
    }

    @Test
    fun imprintFiltersKeepTheirSectionAndUseTheRequestedPage() = runTest {
        val http = StubHttp()
        val url = "${LinovelibDescriptor.BASE_URL}/modules/article/toplist.php?order=lastupdate&sortid=17&page=2"
        http.stub(url, """<div class="rank_d_list"><div class="rank_d_b_name"><a href="/novel/1.html">书</a></div></div>""")
        val plugin = LinovelibSitePlugin(http)
        val request = FeedRequest(SiteId.LINOVELIB, section = "wenku_17", sort = FeedSort.NEWEST, page = 2)
        if (RustParsers.available) {
            assertEquals(url.removePrefix(LinovelibDescriptor.BASE_URL), plugin.nativeTopRequest(request)?.path)
        }
        assertEquals(listOf(FeedSort.NEWEST), plugin.feedSource.supportedSorts(request))
        assertEquals("韩国轻小说", plugin.feedSource.loadFeed(request.copy(sort = FeedSort.POPULAR)).title)
    }

    @Test
    fun emptyOrCyclicChaptersAreNotReturnedAsComplete() = runTest {
        val http = StubHttp()
        val plugin = LinovelibSitePlugin(http)
        val url = "${LinovelibDescriptor.BASE_URL}/novel/1/2.html"
        http.stub(url, """<div id="TextContent"><p>内容加载失败</p></div>""")
        val empty = runCatching { plugin.novelSource.loadChapterContent(url) }.exceptionOrNull()
        assertTrue(empty is SiteException.ParseError)

        val loop = """<div id="TextContent"><p>部分内容</p></div>
            <div class="mlfy_page"><a href="/novel/1/2_2.html">下一页</a></div>"""
        http.stub(url, loop)
        http.stub("${LinovelibDescriptor.BASE_URL}/novel/1/2_2.html", loop)
        val cyclic = runCatching { plugin.novelSource.loadChapterContent(url) }.exceptionOrNull()
        assertTrue(cyclic is SiteException.ParseError)
    }

    @Test
    fun `loads feed detail catalog and multi-page chapter with illustrations`() = runTest {
        val http = StubHttp()
        val passiveScript = """<script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>"""
        http.stub(
            "https://www.linovelib.com/top/lastupdate/1.html",
            """
            <html><body>$passiveScript<div class="rankpage_box">
              <div class="rank_d_list">
                <div class="rank_d_book_img"><a href="/novel/1.html"><img src="/themes/zhpc/images/book-cover-no.svg" data-original="https://www.linovelib.com/files/article/image/0/1/1s.jpg"></a></div>
                <div class="rank_d_book_intro">
                  <div class="rank_d_b_name"><a href="/novel/1.html">恶魔高校DxD</a></div>
                  <div class="rank_d_b_cate"><a>石踏一荣</a>|<a>富士见文库</a>|<a>完结</a></div>
                  <div class="rank_d_b_info">校园奇幻轻小说简介</div>
                </div>
              </div>
            </div></body></html>
            """.trimIndent(),
        )
        http.stub(
            "https://www.linovelib.com/novel/1.html",
            """
            <html><head>$passiveScript
              <meta property="og:novel:author" content="石踏一荣"/>
              <meta property="og:novel:tags" content="校园 奇幻"/>
            </head><body>
              <div class="book-img"><img src="https://www.linovelib.com/files/article/image/0/1/1s.jpg"></div>
              <div class="book-info">
                <h1 class="book-name">恶魔高校DxD</h1>
                <div class="book-label"><a class="state">完结</a><a class="label">富士见文库</a><span><a>校园</a><a>奇幻</a></span></div>
                <div class="book-dec"><p>第一段简介</p><p class="backupname">别名</p></div>
              </div>
            </body></html>
            """.trimIndent(),
        )
        http.stub(
            "https://www.linovelib.com/novel/1/catalog",
            """
            <html><body>$passiveScript<div id="volume-list">
              <div class="volume">
                <a class="volume-cover"><img data-original="https://img3.readpai.com/cover/1/1.jpg"></a>
                <h2 class="v-line">第一卷</h2>
                <ul class="chapter-list">
                  <li><a href="/novel/1/2.html">Life.0</a></li>
                  <li><a href="/novel/1/3.html">Life.1</a></li>
                </ul>
              </div>
            </div></body></html>
            """.trimIndent(),
        )
        http.stub(
            "https://www.linovelib.com/novel/1/2.html",
            """
            <html><body>$passiveScript
              <h1>Life.0</h1>
              <div id="TextContent">
                <p>第一页第一段</p>
                <p>（內容加載失敗！請刷新或更換瀏覽器）</p>
                <img data-original="https://img3.readpai.com/2/1.jpg">
              </div>
              <div class="mlfy_page"><a href="/novel/1/1.html">上一章</a><a href="/novel/1/2_2.html">下一页</a></div>
            </body></html>
            """.trimIndent(),
        )
        http.stub(
            "https://www.linovelib.com/novel/1/2_2.html",
            """
            <html><body>$passiveScript
              <div id="TextContent"><p>第二页内容</p></div>
              <div class="mlfy_page"><a href="/novel/1/2.html">上一页</a><a href="/novel/1/3.html">下一章</a></div>
            </body></html>
            """.trimIndent(),
        )

        val plugin = LinovelibSitePlugin(http)
        val feed = plugin.feedSource.loadFeed(FeedRequest(SiteId.LINOVELIB, sort = FeedSort.NEWEST, page = 1))
        assertEquals(1, feed.items.size)
        assertEquals(MediaKind.NOVEL, feed.items.first().kind)
        assertEquals("https://www.linovelib.com/files/article/image/0/1/1s.jpg", feed.items.first().coverUrl)

        val detail = plugin.novelSource.loadNovelDetail("https://www.linovelib.com/novel/1.html")
        assertEquals("恶魔高校DxD", detail.item.title)
        assertEquals("石踏一荣", detail.authors.first().name)
        assertEquals(2, detail.allChapters.size)

        val chapter = plugin.novelSource.loadChapterContent("https://www.linovelib.com/novel/1/2.html")
        assertEquals("2", chapter.chapterId)
        assertEquals("Life.0", chapter.title)
        assertEquals(3, chapter.blocks.size)
        assertTrue(chapter.blocks[0] is NovelContentBlock.Paragraph)
        assertTrue(chapter.blocks[1] is NovelContentBlock.Image)
        assertEquals("第二页内容", (chapter.blocks[2] as NovelContentBlock.Paragraph).text)
        assertEquals("https://www.linovelib.com/novel/1/3.html", chapter.nextChapterUrl)

        val resolved = plugin.linkResolver.resolve("https://linovelib.com/novel/1/2.html")
        assertEquals(
            ResolvedLink.Novel(SiteId.LINOVELIB, "1", "https://www.linovelib.com/novel/1.html", "2", "https://www.linovelib.com/novel/1/2.html"),
            resolved,
        )
        assertNull(plugin.linkResolver.resolve("https://evil.example/novel/1.html"))
        assertNotNull(plugin.descriptor.networkProfile.referer)
    }
}
