package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for WNACG under armed native mode.
 */
class WnacgRawResponseToCompleteResultTest {
    private val base = "https://www.wnacg.com"

    private suspend fun armed(block: suspend () -> Unit) {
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
    fun feedRawHtmlDecodesCompleteFeedPageThroughNativeParser() = runTest {
        val html = wnacgFeedHtml(
            listOf(77777 to "First Gallery", 88888 to "Second Gallery"),
            nextHref = "/albums-index-page-2.html",
        )
        val http = FakeHttpClientAdapter().apply {
            onUrlText("$base/albums-index-page-1.html", html)
        }
        val plugin = WnacgSitePlugin(http)

        armed {
            val page = plugin.feedSource.loadFeed(FeedRequest(SiteId.WNACG, page = 1))
            assertEquals(listOf("77777", "88888"), page.items.map { it.id })
            assertEquals("First Gallery", page.items[0].title)
            assertEquals(MediaKind.COMIC, page.items[0].kind)
            assertTrue(page.hasMore)
            assertEquals(2, page.nextPage)
        }
    }

    @Test
    fun emptySearchHtmlProducesExplicitEmptyFeedWithoutKotlinFallback() = runTest {
        val http = FakeHttpClientAdapter().apply {
            onMatch({ it.url.contains("/search/index.php") }) { req ->
                FakeHttpClientAdapter.htmlResponse(
                    req.url,
                    """<html><body><div id="bodywrap"><div class="result"><b>0</b></div>
                       <p>沒有找到相關內容</p></div></body></html>""".trimIndent(),
                )
            }
        }
        val plugin = WnacgSitePlugin(http)

        armed {
            val page = plugin.searchSource.search(FeedRequest(SiteId.WNACG, query = "missing"))
            assertTrue(page.items.isEmpty())
            assertFalse(page.hasMore)
        }
    }

    @Test
    fun malformedFeedHtmlRefusesKotlinFallbackWhenArmed() = runTest {
        val plugin = WnacgSitePlugin(FakeHttpClientAdapter())
        val baseUrl = ComicUrl.requireParse("$base/albums-index-page-1.html", SiteId.WNACG)

        armed {
            assertThrows(IllegalStateException::class.java) {
                plugin.rustCards("<html>not a gallery</html>", baseUrl)
            }
        }
    }
}
