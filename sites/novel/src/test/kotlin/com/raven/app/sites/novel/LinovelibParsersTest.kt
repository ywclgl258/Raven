package com.raven.app.sites.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.SiteId
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.select.Selector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HTML fixture contract tests for the Linovelib parser. These pin the selectors that the live site
 * plugin depends on, without any network access.
 */
class LinovelibParsersTest {

    @Test
    fun richBookAndCatalogKeepLineBreaksAndFilterOtherBooks() {
        val info = """<h1 class="book-name">作品 <b>甲</b></h1>
            <div class="book-dec"><p>首段<br>第二行 <b>粗体</b><br><br>末行</p><p class="backupname">略</p></div>"""
        val toc = """<div id="volume-list"><div class="volume">
            <h2 class="v-line"><a href="#">第一卷</a></h2>
            <ul class="chapter-list"><li><a href="/novel/8/2.html"><span>第一</span>话</a></li>
            <li><a href="/novel/9/3.html">其他书</a></li></ul></div></div>"""
        val expected = kotlinCatalog("8", toc)
        val book = if (RustParsers.available) requireNotNull(LinovelibParsers.rustDetail("8", info, toc))
            else LinovelibParsers.parseNovelDetail("8", info, toc)
        assertEquals("作品 甲", book.item.title)
        assertEquals("首段\n第二行 粗体\n\n末行", book.description)
        assertEquals("第一话", expected.single().chapters.single().title)
        assertEquals("第一卷", expected.single().title)
        assertEquals(expected, book.volumes)
        if (RustParsers.available) assertEquals(expected, LinovelibParsers.rustCatalog("8", toc))
    }

    private val topListHtml = """
        <html><body><div class="rankpage_box">
          <div class="rank_d_list">
            <div class="rank_d_book_img"><a href="/novel/1.html">
              <img src="/themes/zhpc/images/book-cover-no.svg" data-original="https://www.linovelib.com/files/1s.jpg">
            </a></div>
            <div class="rank_d_book_intro">
              <div class="rank_d_b_name"><a href="/novel/1.html">恶魔高校DxD</a></div>
              <div class="rank_d_b_cate"><a>石踏一荣</a>|<a>富士见文库</a>|<a>完结</a></div>
              <div class="rank_d_b_info">校园奇幻轻小说简介</div>
            </div>
          </div>
          <div class="rank_d_list">
            <div class="rank_d_b_name"><a href="/comic/9.html">不是小说</a></div>
          </div>
          <div class="rank_d_list">
            <div class="rank_d_b_name"><a href="/novel/2.html">  </a></div>
          </div>
        </div></body></html>
    """.trimIndent()

    @Test
    fun `parseTopList extracts identity cover author tags and summary and filters malformed cards`() {
        val items = LinovelibParsers.parseTopList(topListHtml)

        assertEquals(1, items.size)
        val item = items.single()
        assertEquals(SiteId.LINOVELIB, item.siteId)
        assertEquals("1", item.id)
        assertEquals(MediaKind.NOVEL, item.kind)
        assertEquals("恶魔高校DxD", item.title)
        assertEquals("https://www.linovelib.com/novel/1.html", item.url)
        assertEquals("https://www.linovelib.com/files/1s.jpg", item.coverUrl)
        assertEquals("石踏一荣", item.author?.name)
        assertEquals(listOf("富士见文库", "完结"), item.tags.map { it.label })
        assertEquals("校园奇幻轻小说简介", item.extra["summary"])
    }

    @Test
    fun `parseTopList drops placeholder covers instead of emitting a broken image url`() {
        val html = """
            <div class="rank_d_list">
              <div class="rank_d_book_img"><a href="/novel/3.html">
                <img src="/themes/zhpc/images/book-cover-no.svg">
              </a></div>
              <div class="rank_d_b_name"><a href="/novel/3.html">无封面</a></div>
            </div>
        """.trimIndent()

        assertEquals("", LinovelibParsers.parseTopList(html).single().coverUrl)
    }

    @Test
    fun `parseNovelDetail prefers markup fields and falls back to og meta and a stable placeholder title`() {
        val detailHtml = """
            <html><head>
              <meta property="og:novel:author" content="石踏一荣"/>
              <meta property="og:novel:author_link" content="https://www.linovelib.com/author/1.html"/>
              <meta property="og:novel:tags" content="校园 奇幻"/>
            </head><body>
              <div class="book-img"><img data-original="https://img3.readpai.com/1.jpg"></div>
              <div class="book-info">
                <h1 class="book-name">恶魔高校DxD</h1>
                <div class="book-label"><a class="state">完结</a><a class="label">富士见文库</a></div>
                <div class="book-dec"><p>第一段</p><p>第二段</p><p class="backupname">别名</p></div>
              </div>
            </body></html>
        """.trimIndent()
        val emptyDetail = """<html><body></body></html>"""
        val catalog = """
            <div id="volume-list"><div class="volume">
              <h2 class="v-line">第一卷</h2>
              <ul class="chapter-list">
                <li><a href="/novel/1/2.html">Life.0</a></li>
                <li><a href="/novel/1/3.html">Life.1</a></li>
              </ul>
            </div></div>
        """.trimIndent()

        val detail = LinovelibParsers.parseNovelDetail("1", detailHtml, catalog)
        assertEquals("恶魔高校DxD", detail.item.title)
        assertEquals("https://img3.readpai.com/1.jpg", detail.item.coverUrl)
        assertEquals("完结", detail.statusLabel)
        assertEquals("富士见文库", detail.imprint)
        assertEquals("第一段\n第二段", detail.description)
        assertEquals(2, detail.item.pageCount)
        assertEquals("石踏一荣", detail.authors.single().name)
        assertEquals(listOf("校园", "奇幻"), detail.tags.map { it.label })
        assertEquals(1, detail.volumes.size)

        val fallback = LinovelibParsers.parseNovelDetail("77", emptyDetail, "")
        assertEquals("轻小说 77", fallback.item.title)
        assertEquals(SiteId.LINOVELIB, fallback.item.siteId)
        assertTrue(fallback.volumes.isEmpty())
    }

    @Test
    fun `parseCatalog keeps only chapters that belong to the requested novel and non-empty volumes`() {
        val catalog = """
            <div id="volume-list">
              <div class="volume">
                <h2 class="v-line">第一卷</h2>
                <ul class="chapter-list">
                  <li><a href="/novel/1/2.html">Life.0</a></li>
                  <li><a href="/novel/999/3.html">别人的章节</a></li>
                  <li><a href="/novel/1/not-a-number.html">坏链接</a></li>
                </ul>
              </div>
              <div class="volume">
                <h2 class="v-line">空卷</h2>
                <ul class="chapter-list"><li><a>无 href</a></li></ul>
              </div>
              <div class="volume">
                <h2 class="v-line">第二卷</h2>
                <ul class="chapter-list">
                  <li><a href="/novel/1/4.html">Life.2</a></li>
                  <li><a href="/novel/1/5.html#frag">Life.3</a></li>
                </ul>
              </div>
            </div>
        """.trimIndent()

        val volumes = LinovelibParsers.parseCatalog("1", catalog)

        assertEquals(listOf("第一卷", "第二卷"), volumes.map { it.title })
        assertEquals(listOf("2"), volumes[0].chapters.map { it.id })
        assertEquals(listOf("4", "5"), volumes[1].chapters.map { it.id })
        assertEquals("第二卷", volumes[1].chapters.first().volumeTitle)
        assertEquals("https://www.linovelib.com/novel/1/4.html", volumes[1].chapters.first().url)
    }

    @Test
    fun `parseChapterPage collects paragraphs and images and filters the broken-load notice`() {
        val html = """
            <html><body>
              <h1>Life.0</h1>
              <div id="TextContent">
                <p>第一段</p>
                <p>（內容加載失敗！請刷新或更換瀏覽器）</p>
                <p><img data-original="https://img3.readpai.com/a.jpg">图片段落</p>
                <div><img src="https://img3.readpai.com/b.jpg"></div>
                <div id="show-more-images"><img src="https://img3.readpai.com/skip.jpg"></div>
              </div>
              <div class="mlfy_page">
                <a href="/novel/1/1.html">上一章</a>
                <a href="/novel/1/2_2.html">下一页</a>
              </div>
            </body></html>
        """.trimIndent()

        val page = LinovelibParsers.parseChapterPage(html)

        assertEquals("Life.0", page.title)
        assertEquals(
            listOf(
                NovelContentBlock.Paragraph("第一段"),
                NovelContentBlock.Image(url = "https://img3.readpai.com/a.jpg", referer = "https://www.linovelib.com/"),
                NovelContentBlock.Paragraph("图片段落"),
                NovelContentBlock.Image(url = "https://img3.readpai.com/b.jpg", referer = "https://www.linovelib.com/"),
            ),
            page.blocks,
        )
        assertEquals("/novel/1/1.html", page.prevHref)
        assertEquals("/novel/1/2_2.html", page.nextHref)
        val first = LinovelibParsers.chapterStep(html, "1", "2", true)
        assertEquals(page.copy(nextHref = null, continuation = page.nextHref), first)
        val last = LinovelibParsers.chapterStep(html.replace("2_2.html", "3.html"), "1", "2", false)
        assertEquals(page.copy(prevHref = null, nextHref = "/novel/1/3.html"), last)
    }

    @Test
    fun `parseChapterPage tolerates a missing content container and missing navigation`() {
        val page = LinovelibParsers.parseChapterPage("<html><body><h1>空页</h1></body></html>")

        assertEquals("空页", page.title)
        assertTrue(page.blocks.isEmpty())
        assertNull(page.prevHref)
        assertNull(page.nextHref)
    }

    @Test
    fun `normalizePath only accepts linovelib hosts or rooted paths and strips query and fragment`() {
        assertEquals("/novel/1.html", LinovelibParsers.normalizePath("https://www.linovelib.com/novel/1.html?x=1#frag"))
        assertEquals("/novel/1.html", LinovelibParsers.normalizePath(" https://linovelib.com/novel/1.html#frag "))
        assertEquals("/novel/1.html", LinovelibParsers.normalizePath("/novel/1.html?page=2"))
        assertNull(LinovelibParsers.normalizePath("https://evil.example/novel/1.html"))
        assertNull(LinovelibParsers.normalizePath("novel/1.html"))
        assertNull(LinovelibParsers.normalizePath("   "))
        assertNull(LinovelibParsers.normalizePath(null))
    }

    @Test
    fun `parseNovelPath understands novel catalog chapter and subpage routes`() {
        assertEquals("12" to null, LinovelibParsers.parseNovelPath("/novel/12.html"))
        assertEquals("12" to null, LinovelibParsers.parseNovelPath("/novel/12/catalog"))
        assertEquals("12" to null, LinovelibParsers.parseNovelPath("/novel/12/catalog/"))
        assertEquals("12" to "34", LinovelibParsers.parseNovelPath("/novel/12/34.html"))
        assertEquals("12" to "34", LinovelibParsers.parseNovelPath("/novel/12/34_2.html"))
        assertNull(LinovelibParsers.parseNovelPath("/novel/abc.html"))
        assertNull(LinovelibParsers.parseNovelPath("https://www.linovelib.com/novel/1.html"))
        assertNull(LinovelibParsers.parseNovelPath(null))
    }

    @Test
    fun `isSameChapterSubpage matches only the same novel and chapter`() {
        assertTrue(LinovelibParsers.isSameChapterSubpage("12", "34", "/novel/12/34_3.html"))
        assertTrue(!LinovelibParsers.isSameChapterSubpage("12", "34", "/novel/11/34_3.html"))
        assertTrue(!LinovelibParsers.isSameChapterSubpage("12", "34", "/novel/12/35_3.html"))
        assertTrue(!LinovelibParsers.isSameChapterSubpage("12", "34", "/novel/12/34.html"))
        assertTrue(!LinovelibParsers.isSameChapterSubpage("12", "34", null))
    }

    private fun kotlinCatalog(novelId: String, catalogHtml: String): List<NovelVolume> {
        val doc = Jsoup.parse(catalogHtml, LinovelibDescriptor.BASE_URL)
        val heading = Selector.evaluatorOf("h2.v-line")
        val cover = Selector.evaluatorOf("a.volume-cover img")
        val links = Selector.evaluatorOf("ul.chapter-list li a[href]")
        val chapter = LinovelibParsers.CHAPTER_LINK_REGEX.toPattern().matcher("")
        return doc.select("div#volume-list div.volume").mapNotNull { vol ->
            val volumeTitle = vol.selectFirst(heading)?.text()?.trim().orEmpty()
            val volumeCover = resolveImageAttr(vol.selectFirst(cover))
            val chapters = vol.select(links).mapNotNull { a ->
                val path = LinovelibParsers.normalizePath(a.attr("href")) ?: return@mapNotNull null
                if (!chapter.reset(path).matches() || chapter.group(1) != novelId) return@mapNotNull null
                val chapterId = chapter.group(2) ?: return@mapNotNull null
                val chapterTitle = a.text().trim()
                if (chapterTitle.isEmpty()) return@mapNotNull null
                NovelChapterRef(
                    id = chapterId,
                    title = chapterTitle,
                    url = "${LinovelibDescriptor.BASE_URL}$path",
                    volumeTitle = volumeTitle,
                )
            }
            if (chapters.isEmpty()) null else NovelVolume(volumeTitle, volumeCover, chapters)
        }
    }

    private fun resolveImageAttr(img: Element?): String {
        if (img == null) return ""
        val candidates = listOf(img.attr("data-original"), img.attr("data-src"), img.attr("src"))
        for (raw in candidates) {
            val cleaned = raw.trim()
            if (cleaned.isEmpty() || cleaned.startsWith("data:") || cleaned.contains(PLACEHOLDER_COVER)) continue
            return LinovelibParsers.resolveImageUrl(cleaned)
        }
        return ""
    }

    private companion object {
        private const val PLACEHOLDER_COVER = "book-cover-no.svg"
    }
}
