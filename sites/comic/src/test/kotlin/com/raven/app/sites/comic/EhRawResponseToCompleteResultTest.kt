package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class EhRawResponseToCompleteResultTest {
    private val galleryUrl = "https://e-hentai.org/g/2001001/abcdef1234/"
    private val galleryHtml = """
        <h1 id="gn">Title</h1><h1 id="gj">別名</h1>
        <div id="gdc"><div class="cn">Manga</div></div>
        <span id="rating_label">Average: 4.5</span><span id="rating_count">120</span>
        <span id="favcount">1,234 times</span>
        <table id="gdd">
            <tr><td>Length:</td><td>32 pages</td></tr>
            <tr><td>Language:</td><td>English</td></tr>
            <tr><td>Posted:</td><td>24 June</td></tr>
            <tr><td>File Size:</td><td>8 MB</td></tr>
        </table>
        <div id="gdt"><a href="/s/aaaa1111/2001001-1">1</a></div>
    """.trimIndent()

    private fun parser(): EhHtmlParser {
        val plugin = EhentaiSitePlugin(FakeHttpClientAdapter(), InMemorySiteSessionStore())
        return EhHtmlParser(plugin.descriptor, SiteId.EHENTAI, false, plugin.linkResolver)
    }

    private fun armed(block: () -> Unit) {
        assumeTrue(RustParsers.load())
        assertTrue(RustContract.handshake())
        try {
            RustContract.setLegacyForbidden(true)
            block()
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    @Test
    fun pageImageDecodesDisplayOriginalTokenAndSizeThroughNativeParserWhenArmed() = armed {
        val parser = parser()
        val pageUrl = "https://e-hentai.org/s/aaaa1111/2001001-1"
        val html = """
            <img id="img" src="/display.jpg">
            <a onclick="nl('1234-5')">Reload</a>
            <a href="/fullimg.php?id=1">Download original 2000 x 3000, size: 4.25 MB</a>
        """.trimIndent()
        val originalUrl = "https://e-hentai.org/fullimg.php?id=1"
        for (preferOriginal in listOf(false, true)) {
            val page = parser.parsePageImage(html, pageUrl, 1, preferOriginal)
            assertEquals(if (preferOriginal) originalUrl else "https://e-hentai.org/display.jpg", page.imageUrl)
            assertEquals("1234-5", page.reloadToken)
            assertEquals(originalUrl, page.originalImageUrl)
            assertEquals("4.25 MB", page.originalSizeLabel)
        }
    }

    @Test
    fun pageImageQuotaExceededAndMissingImageWorkThroughNativeParserWhenArmed() = armed {
        val parser = parser()
        val pageUrl = "https://e-hentai.org/s/aaaa1111/2001001-1"
        for (file in listOf("509.gif", "509S.GIF")) {
            assertThrows(SiteException.QuotaExceeded::class.java) {
                parser.parsePageImage("""<img id="img" src="/$file">""", pageUrl, 1, preferOriginal = false)
            }
        }
        assertThrows(SiteException.ParseError::class.java) {
            parser.parsePageImage("""<img src="/other.jpg">""", pageUrl, 1, preferOriginal = true)
        }
    }

    @Test
    fun commentsDecodeRawGalleryHtmlThroughNativeParserWhenArmed() = armed {
        val html = """
            <div id="cdiv">
                <div class="c1"></div>
                <div class="c1">
                    <div class="c3">Posted on 24 June by: <a>User</a></div>
                    <div class="c6">Line one<br>Line two\nLine three</div>
                    <div class="c5"><span id="comment_score_2">-9 points</span></div>
                </div>
                <div class="c1"><div class="c6" id="comment_42">Reply</div></div>
                <div class="c1"><div class="c6"><br> </div></div>
            </div>
        """.trimIndent()
        val comments = parseEhGalleryComments(html)
        assertEquals(listOf("c2", "42"), comments.map { it.id })
        assertEquals("Line one\nLine two\nLine three", comments.first().body)
        assertEquals("User", comments.first().author)
        assertEquals("24 June", comments.first().timestampLabel)
        assertEquals(-9, comments.first().likes)
        assertEquals("匿名", comments.last().author)
    }

    @Test
    fun previewLinksDecodeRawHtmlThroughNativeParserWhenArmed() = armed {
        val html = """
            <div id="gdt">
                <a href="https://example.org/s/aa/42-2"></a>
                <a href="/s/bb/42-2"><img data-src=" " src="/second.jpg"></a>
                <a href="/s/cc/42-2"><img src="/duplicate.jpg"></a>
                <a href="/s/dd/42-1"><img data-src="https://exhentai.org/t/first.jpg?v=1" src="/placeholder.jpg"></a>
                <a href="/s/ee/42-3"></a>
            </div>
        """.trimIndent()
        for ((siteId, host) in listOf(SiteId.EHENTAI to "e-hentai.org", SiteId.EXHENTAI to "exhentai.org")) {
            val descriptor = EhSharedEngine.buildDescriptor(siteId, "Catalog", host)
            val parser = EhHtmlParser(descriptor, siteId, siteId == SiteId.EXHENTAI, EhLinkResolver(descriptor, siteId))
            val pages = parser.parsePreviewLinks(html, "https://$host/g/42/abcdef1234/")
            assertEquals(listOf(1, 2, 3), pages.map { it.index })
            assertEquals(
                listOf("https://$host/s/dd/42-1", "https://$host/s/bb/42-2", "https://$host/s/ee/42-3"),
                pages.map { it.pageUrl },
            )
            assertEquals(
                listOf("https://ehgt.org/first.jpg?v=1", "https://$host/second.jpg", null),
                pages.map { it.thumbUrl },
            )
        }
    }

    @Test
    fun galleryDetailFactsDecodeRawHtmlThroughNativeParserWhenArmed() = armed {
        val detail = parser().parseGalleryDetail(galleryHtml, galleryUrl)
        assertEquals("Title", detail.item.title)
        assertEquals("別名", detail.item.extra["japaneseTitle"])
        assertEquals("Manga", detail.item.extra["category"])
        assertEquals(32, detail.pageCount)
        assertEquals("120", detail.item.extra["ratingCount"])
        assertEquals(1234L, detail.item.likes)
        assertEquals(4.5f, detail.item.rating)
        assertEquals("English", detail.item.language)
        assertEquals("24 June", detail.item.dateLabel)
        assertEquals("8 MB", detail.fileSizeLabel)
        assertEquals("別名\nManga · 24 June · 8 MB · 1234 次收藏", detail.description)
        assertTrue(detail.tags.isEmpty())
        assertTrue(detail.comments.isEmpty())
    }

    @Test
    fun nonAsciiDigitsInDetailRefuseKotlinFallbackWhenArmed() = armed {
        val parser = parser()
        val error = assertThrows(IllegalStateException::class.java) {
            parser.parseGalleryDetail(galleryHtml.replace("32 pages", "３２ pages"), galleryUrl)
        }
        assertTrue(error.message.orEmpty().contains("operation 384"))
    }

    @Test
    fun feedListingsDecodeRawHtmlThroughNativeParserWhenArmed() = armed {
        val duplicates = """
            <table class="itg">
                <tr><td><a href="/g/3001/abcdef1234/">First</a><i title="language:japanese"></i></td></tr>
                <tr><td><a href="/g/3001/abcdef1234/">Duplicate</a><i title="language:chinese"></i></td></tr>
            </table>
        """.trimIndent()
        val html = duplicates + """
            <div class="itg">
                <div class="gl1t"><a href="https://example.org/g/3002/abcdef1234/">Foreign</a>
                    <i class="gt" title="language:chinese"></i></div>
                <div class="gl1t">
                    <a href="/g/3003/abcdef1234/"><div class="glink">第１２卷</div></a>
                    <img data-src="/cover.jpg" src="/placeholder.jpg" width="100" style="height:200px">
                    <div class="cn">Manga</div><div id="posted_3003">24 June</div>
                    <a href="/uploader/Alice">Alice</a>
                    <i title="language:translated"></i><i title="language:Chinese"></i>
                    <i class="gt" title="Artist:Demo"></i><i class="gtl" title="artist:demo"></i>
                    <div>1,024 pages</div>
                </div>
            </div>
        """.trimIndent()
        for ((siteId, host) in listOf(SiteId.EHENTAI to "e-hentai.org", SiteId.EXHENTAI to "exhentai.org")) {
            val descriptor = EhSharedEngine.buildDescriptor(siteId, "Catalog", host)
            val parser = EhHtmlParser(descriptor, siteId, siteId == SiteId.EXHENTAI, EhLinkResolver(descriptor, siteId))
            fun feed(body: String) = parser.parseFeed(body, descriptor.baseUrl, 1, ComicLanguage.CHINESE, "Catalog")

            assertTrue(feed(duplicates).items.isEmpty())
            val item = feed(html).items.single()
            assertEquals(siteId, item.siteId)
            assertEquals("3003", item.id)
            assertEquals("https://$host/g/3003/abcdef1234/", item.url)
            assertEquals("第１２卷", item.title)
            assertEquals("https://$host/cover.jpg", item.coverUrl)
            assertEquals(0.5f, item.coverAspectRatio)
            assertEquals(1024, item.pageCount)
            assertEquals("chinese", item.language)
            assertEquals("Manga", item.extra["category"])
            assertEquals("24 June", item.dateLabel)
            assertEquals("Alice", item.author?.name)
            assertEquals(listOf("artist:Demo", "manga"), item.tags.map { it.slug })
        }
    }

    @Test
    fun nonAsciiPageCountInFeedRefusesKotlinFallbackWhenArmed() = armed {
        val html = """
            <table class="itg"><tr><td>
                <a href="/g/3001/abcdef1234/">Title</a><div>１２ pages</div>
            </td></tr></table>
        """.trimIndent()
        val error = assertThrows(IllegalStateException::class.java) {
            parser().parseFeed(html, "https://e-hentai.org/", 1, ComicLanguage.ALL, "Catalog")
        }
        assertTrue(error.message.orEmpty().contains("operation 373"))
    }
}
