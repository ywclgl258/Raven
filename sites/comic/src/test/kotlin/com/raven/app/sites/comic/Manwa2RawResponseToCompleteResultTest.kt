package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for Manwa2 under armed native mode.
 */
class Manwa2RawResponseToCompleteResultTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val parser = Manwa2Parser(
        descriptor = Manwa2SitePlugin.DESCRIPTOR,
        extractComicId = { url -> Regex("""/comic/(\d+)""").find(url)?.groupValues?.get(1) },
        rewriteImageHost = { raw, _ -> raw },
    )

    private fun armed(block: () -> Unit) {
        assumeTrue(RustParsers.load())
        assertTrue("native contract must be available", RustContract.handshake())
        RustContract.setLegacyForbidden(true)
        try {
            block()
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    @Test
    fun cateHtmlAndChaptersDecodeThroughNativeParsers() {
        val html = """
            <html><body>
              <a href="/comic/777" title="Demo Comic"><img data-src="https://tu.mwzu.cc/777.webp"/></a>
              <a href="/cate?page=2">下一页</a>
            </body></html>
        """.trimIndent()
        val chapters = json.parseToJsonElement(
            """[{"id":302,"title":"Chapter 2","sortId":"2"},{"id":301,"title":"Chapter 1","sortId":"1"},{"id":301,"title":"Dup","sortId":"1"}]""",
        ).jsonArray

        armed {
            val (items, hasMore) = parser.parseCateHtml(html, "manwauu.cc", 1)
            assertEquals(listOf("777"), items.map { it.id })
            assertEquals("Demo Comic", items.single().title)
            assertEquals("https://tu.mwzu.cc/777.webp", items.single().coverUrl)
            assertTrue(hasMore)

            val ordered = parser.parseChapters(chapters)
            assertEquals(listOf("301", "302"), ordered.map { it.id })
        }
    }

    @Test
    fun emptyCateHtmlReturnsEmptyWithoutKotlinFallbackWhenArmed() {
        armed {
            val (items, hasMore) = parser.parseCateHtml("<html>empty</html>", "manwauu.cc", 1)
            assertTrue(items.isEmpty())
            assertTrue(!hasMore)
        }
    }
}
