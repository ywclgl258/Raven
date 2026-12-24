package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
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
}
