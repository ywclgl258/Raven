package com.raven.app.sites.novel

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import java.net.URI
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SfacgSitePluginTest {

    private class RecordingHttp(
        private val handler: (SiteHttpRequest) -> String,
    ) : HttpClientAdapter {
        val requests = mutableListOf<SiteHttpRequest>()

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            return SiteHttpResponse(code = 200, finalUrl = request.url, body = handler(request).toByteArray())
        }
    }

    private val searchHtml = """
        <html><body>
        <ul style="width:100%">
        <li class="Conjunction"><img src="//rs.sfacg.com/cover/1.jpg" alt="我才不是魔法少女" /></li>
        <li><strong class="F14PX"><a href="https://book.sfacg.com/Novel/95259" class="orange_link2">我才不是魔法少女</a></strong><br />
        综合信息： 吃土的书语/2020/3/16 17:30:02<br />
        为什么别人的超能力如此帅气拉风，而我就必须变成魔法少女战斗呢？</li>
        </ul>
        <ul style="width:100%">
        <li class="Conjunction"><img src="//rs.sfacg.com/cover/2.jpg" alt="哥哥我是魔法少女有问题吗？" /></li>
        <li><strong class="F14PX"><a href="https://book.sfacg.com/Novel/627189" class="orange_link2">哥哥我是魔法少女有问题吗？</a></strong><br />
        综合信息： 拾叶小洛/2024/3/30 22:31:05<br />
        作为一个丧葬专业的社会实习青年。</li>
        </ul>
        </body></html>
    """.trimIndent()

    private val listHtml = """
        <html><body>
        <ul class="Comic_Pic_List">
        <li class="Conjunction"><a href="/Novel/786470/"><img src="http://rs.sfacg.com/web/novel/images/NovelCover/Big/2026/10/a.jpg" /></a></li>
        <li><strong><a href="/Novel/786470/">转生都市：什么叫做开局烟战</a></strong><br />
        作 者： <a href="/Club/196027/">梧厄枔yl</a><br />
        综合信息： <span class="font_red">6.0分</span> / <a href="/List/?tid=21">魔幻</a> / 2026/12/9 / 142263字<br />
        这是平凡的普通男大转生到残酷的都市的故事。</li>
        </ul>
        </body></html>
    """.trimIndent()

    private val rankHtml = """
        <html><body>
        <ul class="bd_PHB">
        <li class="bd_PHB_li1">SF轻小说月度月票榜</li>
        <li class="bd_PHB_list"><span>排名</span><span>小说名称</span>票数</li>
        <li class="bd_PHB_list"><span>1</span><span><a href="http://book.sfacg.com/Novel/750700/">黑道公主的我还能怎么堕落？</a></span>884</li>
        <li class="bd_PHB_list"><span>2</span><span><a href="http://book.sfacg.com/Novel/789761/">这个宗门里只有小女孩</a></span>666</li>
        </ul>
        </body></html>
    """.trimIndent()

    private val detailHtml = """
        <html><head>
        <meta name="keywords" content="我才不是魔法少女,吃土的书语" />
        </head><body>
        <div class="books-box"><div class="figure">
        <div class="pic"><a href="/Novel/95259/"><img src="http://rs.sfacg.com/web/novel/images/NovelCover/Big/2020/03/b.jpg" /></a></div>
        <div class="content"><h4 class="book-title">我才不是魔法少女</h4>
        <p class="summary big-profiles">为什么别人的超能力如此帅气拉风。</p></div>
        </div></div>
        </body></html>
    """.trimIndent()

    private val catalogHtml = """
        <html><body>
        <div class="story-catalog">
        <div class="catalog-hd"><h3 class="catalog-title">第一卷 觉醒</h3></div>
        <div class="catalog-list"><ul>
        <li><a href="/Novel/95259/400953/3424534/" title="写在前面">写在前面</a></li>
        <li><a href="/Novel/95259/400953/3424540/" title="第一章 她恐怕是现如今最强的觉醒者了吧？">第一章</a></li>
        <li><a href="/vip/c/3431884/" title="第二章 老子突然改主意了！"><span class="icn_vip">VIP</span>第二章</a></li>
        </ul></div>
        </div>
        <div class="story-catalog">
        <div class="catalog-hd"><h3 class="catalog-title">番外卷</h3></div>
        <div class="catalog-list"><ul>
        <li><a href="/Novel/95259/400954/3424550/" title="番外 其一">番外 其一</a></li>
        </ul></div>
        </div>
        </body></html>
    """.trimIndent()

    private val chapterHtml = """
        <html><head><title>我才不是魔法少女 - 第一章 觉醒 - 小说全文阅读 - SF轻小说</title></head>
        <body><div class="article-content font16" id="ChapterBody">
        <p>远处响了一声爆炸声。</p>
        <p>那脚微动了一下。</p>
        <p>   </p>
        </div></body></html>
    """.trimIndent()

    private val paywalledHtml = """
        <html><head><title>我才不是魔法少女 - 第二章 - 小说全文阅读 - SF轻小说</title></head>
        <body><div class="article-content font16" id="ChapterBody"></div></body></html>
    """.trimIndent()

    @Test
    fun `search parses the site search endpoint without pagination`() = runTest {
        val http = RecordingHttp { searchHtml }
        val plugin = SfacgSitePlugin(http)

        val page = plugin.searchSource.search(
            FeedRequest(SiteId.SFACG, query = "魔法", scope = SearchScope.ALL),
        )

        assertEquals(listOf("95259", "627189"), page.items.map { it.id })
        assertEquals("我才不是魔法少女", page.items.first().title)
        assertEquals("https://rs.sfacg.com/cover/1.jpg", page.items.first().coverUrl)
        assertEquals("吃土的书语", page.items.first().author?.name)
        assertEquals(2, page.totalCount)
        assertTrue(page.items.first().extra["summary"].orEmpty().contains("魔法少女战斗"))
        val url = http.requests.single().url
        assertTrue(url.startsWith("https://s.sfacg.com/?Key="))
        assertTrue(url.contains("SS=0"))
    }

    @Test
    fun `list and ranked feeds expose covers, authors and word counts`() = runTest {
        val http = RecordingHttp { request ->
            if (URI(request.url).rawPath.contains("/rank/")) rankHtml else listHtml
        }
        val plugin = SfacgSitePlugin(http)

        val home = plugin.feedSource.loadHome(com.raven.app.core.model.ComicLanguage.ALL)
        assertEquals(1, home.heroItems.size)
        assertEquals("786470", home.heroItems.single().id)
        assertEquals("梧厄枔yl", home.heroItems.single().author?.name)
        assertEquals("142263", home.heroItems.single().extra["wordCount"])
        assertEquals(listOf("latest", "rank"), home.sections.map { it.id })
        assertEquals("750700", home.sections.last().items.first().id)

        val rankedPage = plugin.feedSource.loadFeed(FeedRequest(SiteId.SFACG, sort = com.raven.app.core.model.FeedSort.POPULAR))
        assertEquals(2, rankedPage.items.size)
        assertTrue(!rankedPage.hasMore)
    }

    @Test
    fun `detail and catalog list free chapters and skip vip entries`() = runTest {
        val http = RecordingHttp { request ->
            if (request.url.endsWith("/MainIndex/")) catalogHtml else detailHtml
        }
        val plugin = SfacgSitePlugin(http)

        val detail = plugin.novelSource.loadNovelDetail("https://book.sfacg.com/Novel/95259/")

        assertEquals("我才不是魔法少女", detail.item.title)
        assertEquals("https://rs.sfacg.com/web/novel/images/NovelCover/Big/2020/03/b.jpg", detail.item.coverUrl)
        assertEquals("吃土的书语", detail.item.author?.name)
        assertEquals(2, detail.volumes.size)
        assertEquals(listOf("3424534", "3424540"), detail.volumes.first().chapters.map { it.id })
        assertEquals("第一章 她恐怕是现如今最强的觉醒者了吧？", detail.volumes.first().chapters[1].title)
        assertEquals(3, detail.item.pageCount)
    }

    @Test
    fun `chapter page yields paragraphs and paywalled pages fail explicitly`() = runTest {
        val http = RecordingHttp { request ->
            if (request.url.contains("3424540")) chapterHtml else paywalledHtml
        }
        val plugin = SfacgSitePlugin(http)

        val content = plugin.novelSource.loadChapterContent("https://book.sfacg.com/Novel/95259/400953/3424540/")
        assertEquals("第一章 觉醒", content.title)
        assertEquals(listOf("远处响了一声爆炸声。", "那脚微动了一下。"), content.blocks.map { (it as com.raven.app.core.model.NovelContentBlock.Paragraph).text })

        val error = runCatching {
            plugin.novelSource.loadChapterContent("https://book.sfacg.com/Novel/95259/400953/3424541/")
        }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden)
    }

    @Test
    fun `link resolver accepts novel and chapter urls and rejects foreign hosts`() {
        val plugin = SfacgSitePlugin(RecordingHttp { "" })

        val detailLink = plugin.linkResolver.resolve("https://book.sfacg.com/Novel/95259/")
        assertEquals(SiteId.SFACG, (detailLink as com.raven.app.core.sitespi.ResolvedLink.Novel).siteId)
        assertEquals("95259", detailLink.id)
        assertEquals(null, detailLink.chapterId)

        val chapterLink = plugin.linkResolver.resolve("http://book.sfacg.com/Novel/95259/400953/3424540/")
        assertEquals("3424540", (chapterLink as com.raven.app.core.sitespi.ResolvedLink.Novel).chapterId)
        assertEquals(null, plugin.linkResolver.resolve("https://www.linovelib.com/novel/1.html"))
    }
}
