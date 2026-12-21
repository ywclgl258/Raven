package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BookMarkupInteropTest {
    @Test
    fun baoziNestedCardsChaptersAndReaderLinksKeepAllFields() {
        val plugin = BaozimhSitePlugin(FakeHttpClientAdapter())
        val host = plugin.descriptor.defaultHost
        val parser = plugin.parser
        val body = """<h1 class="comics-detail__title"><span>第一</span>册</h1>
            <div id="chapter-items"><div class="comics-chapters">
              <a href="/user/page_direct?comic_id=work&amp;section_slot=1&amp;chapter_slot=3">
                <div><span>第三话</span><i></i></div>
              </a>
            </div></div>
            <div class="comics-card"><a class="comics-card__poster" href="/comic/other"><amp-img src="/cover.jpg"></amp-img></a>
              <div class="comics-card__title"><h3>书名<b>二</b></h3></div><small class="tags">甲、<span>乙</span></small>
            </div>"""
        val doc = Jsoup.parse(body, "https://$host")
        val cards = parser.parseCardElements(doc, host)
        val expected = parser.parseComicDetail(doc, "work", host)
        assertEquals("书名二", cards.single().title)
        assertEquals(BaozimhParser.ChapterEntry("1_3", "第三话"), expected.chapters.single())
        assertEquals(cards, parser.parseCardElements(body, host))
        assertEquals(expected, parser.parseComicDetail(body, "work", host))
        val chapter = """<amp-state id="chapter2Src"><script type="application/json">{"url":"http://example.test/p"}</script></amp-state>
            <div class="comic-contain"><img src="https://example.test/p"></div>
            <div class="next_chapter"><a href="1_3_2.html"><i></i><span>下一頁</span></a></div>"""
        val page = BaozimhParser.ChapterPage(listOf("https://example.test/p"), "1_3_2.html")
        assertEquals(page, parser.parseChapterPage(chapter, "https://$host"))
        if (RustParsers.available) {
            assertEquals(cards, parser.nativeCards(body, host))
            assertEquals(expected, parser.nativeDetail(body, "work", host))
            assertEquals(page, parser.nativeChapterPage(chapter))
        }
    }

    @Test
    fun guaziSharedCoverAndTitleKeepPaginationAndLockedChapters() {
        val descriptor = GuazimanhuaSitePlugin.DESCRIPTOR
        val parser = GuaziParser(descriptor)
        val url = "${descriptor.baseUrl}/comic.php?id=1"
        val body = """<h1>原作</h1>
            <article class="comic-card"><a href="comic.php?id=2"><img src="/img.png"><span>更新</span></a>
             <h3><a href="comic.php?id=2">作品<em>二</em></a></h3><div class="meta">作者 · <span>分类</span></div>
            </article><a href="?page=2">下一页</a>
            <a href="/chapter.php?id=11"><span>第一话</span><em>已鎖定</em></a>
            <a href="/chapter.php?id=12"><span>第二话</span><em>预告</em></a>"""
        val doc = Jsoup.parse(body, url)
        val cards = parser.parseComicCards(doc)
        val chapters = parser.parseChapterEntries(doc, strict = true)
        val detail = GuaziParser.Detail("原作", "", parser.parseComicMetadata(doc), chapters, cards)
        assertEquals("作品二", cards.single().title)
        assertEquals("第一话已鎖定", chapters.first().title)
        assertTrue(chapters.first().locked)
        assertEquals(detail, parser.parseDetail(body, url))
        if (RustParsers.available) {
            val listing = requireNotNull(parser.parseListing(body, url, rank = false))
            assertEquals(cards, listing.items)
            assertEquals(doc.select("a[href]").map { it.absUrl("href") }, listing.links)
            assertEquals(chapters, parser.nativeChapterEntries(body, strict = true))
            assertEquals(detail, parser.nativeDetail(body, url))
        }
    }

    @Test
    fun overlappingChapterImagesKeepTheirOriginalSegmentOffsets() {
        val root = "https://reader.example/comic/chapter/title"
        val parts = listOf(
            BaoziChapterPart("0_1", listOf("a", "b")),
            BaoziChapterPart("0_1_2", listOf("b", "c", "d")),
        )
        val pages = nativeChapterPages(root, "0_1", parts)
        if (RustParsers.available) {
            val stitched = requireNotNull(pages)
            assertEquals(listOf("a", "b", "c", "d"), stitched.map { it.imageUrl })
            assertEquals("$root/0_1.html#2", stitched[1].pageUrl)
            assertEquals("$root/0_1_2.html?offset=1#3", stitched[2].pageUrl)
            assertEquals("$root/0_1_2.html?offset=2#4", stitched[3].pageUrl)
        }
    }

    @Test
    fun wnacgEmptySearchNeedsVisibleEvidenceAndCannotHideBrokenRows() {
        val plugin = WnacgSitePlugin(FakeHttpClientAdapter())
        val url = "${plugin.descriptor.baseUrl}/search/index.php?q=missing&p=1"
        val request = FeedRequest(SiteId.WNACG, query = "missing")
        val zero = """<div id="bodywrap"><p class="result">共 <b>0</b> 条 / <b>123,456</b></p></div>"""
        val base = ComicUrl.requireParse(url, SiteId.WNACG)
        val empty = plugin.parseFeed(zero, url, request, "missing")
        assertTrue(empty.items.isEmpty())
        assertNull(empty.nextPage)
        if (RustParsers.available) {
            assertEquals(WnacgCards(emptyList(), emptyList(), null), plugin.rustCards(zero, base))
            val tag = ComicUrl.requireParse("${plugin.descriptor.baseUrl}/albums-index-page-1-tag-test.html", SiteId.WNACG)
            val shell = """<div id="bodywrap"><div class="paginator"></div></div>"""
            assertTrue(requireNotNull(plugin.rustCards(shell, tag)).entries.isEmpty())
            assertNull(plugin.rustCards(shell, base))
        }
        listOf(
            zero.replace(">0<", ">9<"),
            "$zero<div class='gallary_item'></div>",
            "<script>没有找到</script><p>verify</p>",
        ).forEach { broken ->
            assertNull(plugin.rustCards(broken, base))
            assertThrows(SiteException.ParseError::class.java) {
                plugin.parseFeed(broken, url, request, "missing")
            }
        }
    }

    @Test
    fun guaziExplicitEmptyResultDoesNotLeakSidebarOrPagerIntoResults() {
        val descriptor = GuazimanhuaSitePlugin.DESCRIPTOR
        val parser = GuaziParser(descriptor)
        val url = "${descriptor.baseUrl}/category.php?keyword=none"
        val html = """<p>无<span>结果</span></p><aside><a href="comic.php?id=1">推荐</a></aside>
            <a href="?page=2">下一页</a>"""
        if (RustParsers.available) {
            assertEquals(GuaziParser.Listing(emptyList(), emptyList()), parser.parseListing(html, url, false))
            assertNull(parser.parseListing("<script>无结果</script><p>verify</p>", url, false))
            assertNull(parser.parseListing("<div class='card'><a href='comic.php?id=1'></a></div>", url, false))
        }
    }

    @Test
    fun wnacgLabelsAndDescriptionHandleLinkedValuesAndExplicitLineBreaks() {
        val plugin = WnacgSitePlugin(FakeHttpClientAdapter())
        val url = "${plugin.descriptor.baseUrl}/photos-index-aid-12.html"
        val body = """<h2><span>前</span>后</h2>
           <div class="uwconn"><label>分類：<a href="/list">漫画</a></label>
              <label>頁數：<strong>21</strong> 張</label><p>简介：甲<br>乙  <b>丙</b></p>
           </div><div class="uwuinfo"><p><i></i>作者</p></div>"""
        val meta = if (RustParsers.available) requireNotNull(plugin.nativeMetadata(body, url))
            else plugin.readMetadata(body, url)
        assertEquals("前后", meta.title)
        assertEquals("漫画", meta.category)
        assertEquals(21, meta.declaredCount)
        assertEquals("作者", meta.uploader)
        assertEquals("甲\n乙  丙", meta.description)
    }

    @Test
    fun jmCompleteChapterKeepsEveryPageAndValidatesTheOriginalSource() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JmcomicSitePlugin(http)
        val url = "${plugin.descriptor.baseUrl}/photo/500010"
        val body = jmChapterHtml()
            .replace("JM Multi-Chapter Title", "<span>第１卷</span> &amp; <b>副标题</b>")
            .replace("var aid = 500010;", "let aid=999;const aid='500010';")
        val page = JmPublicPage(body, url)
        val expected = plugin.parseChapter(page.document(), "500010")
        assertEquals("第１卷 & 副标题 第1話", expected.title)
        assertEquals(2, expected.pages.size)
        http.onUrlText(url, body)
        assertEquals(expected, plugin.loadChapter("500010", forceReload = true))
        if (RustParsers.available) {
            assertEquals(expected, plugin.htmlParser.nativeChapter(page, "500010"))
            listOf(
                body.replace("cdn-msp.18comic.ink", "other.invalid"),
                body.replace("aid='500010'", "aid='500012'"),
                body.replace("/photos/500010/", "/photos/500012/"),
            ).forEach { invalid ->
                val badPage = JmPublicPage(invalid, url)
                val error = assertThrows(SiteException.ParseError::class.java) {
                    plugin.parseChapter(badPage.document(), "500010")
                }
                val native = assertThrows(SiteException.ParseError::class.java) {
                    plugin.htmlParser.nativeChapter(badPage, "500010")
                }
                assertEquals(error.message, native.message)
            }
        }
    }

    @Test
    fun jmChapterRefusesPartialResultsAndPreservesPaymentNoticeErrors() {
        val plugin = JmcomicSitePlugin(FakeHttpClientAdapter())
        val url = "${plugin.descriptor.baseUrl}/photo/500010"
        val damaged = JmPublicPage(jmChapterHtml().replace("data-page=\"1\"", "data-page=\"x\""), url)
        assertNull(plugin.htmlParser.nativeChapter(damaged, "500010"))
        assertThrows(SiteException.ParseError::class.java) { plugin.parseChapter(damaged.document(), "500010") }
        val notice = JmPublicPage(
            """<h1 class="pull-left">Title</h1>
                <div class="scramble-page thewayhome"><a href="/payment">Notice</a></div>""",
            url,
        )
        assertNull(plugin.htmlParser.nativeChapter(notice, "500010"))
        assertThrows(SiteException.Unsupported::class.java) { plugin.parseChapter(notice.document(), "500010") }
    }

    @Test
    fun jmOverlayAndRichTitleAreEquivalentToJsoup() {
        val plugin = JmcomicSitePlugin(FakeHttpClientAdapter())
        val page = JmPublicPage(
            """<div class="list-col"><a class="thumb-overlay" href="/album/500001"><img src=""></a>
                <div class="video-title"><i></i>系列 <b>三</b></div>
                <div class="tags"><a>#分类<small>1</small></a></div>
                <span class="love-count"><i></i>12</span></div>""",
            "${plugin.descriptor.baseUrl}/albums?o=mr",
        )
        val request = FeedRequest(SiteId.JMCOMIC)
        val expected = plugin.htmlParser.parseFeed(page.document(), request, "作品")
        assertEquals("系列 三", expected.items.single().title)
        if (RustParsers.available) {
            assertEquals(expected, plugin.htmlParser.nativeFeed(page, request, "作品"))
        }
    }
}
