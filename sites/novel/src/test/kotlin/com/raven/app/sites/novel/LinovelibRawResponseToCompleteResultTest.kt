package com.raven.app.sites.novel

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for Linovelib under armed native mode.
 */
class LinovelibRawResponseToCompleteResultTest {
    private val base = "https://www.linovelib.com"

    private class StubHttp(private val pages: Map<String, String>) : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse =
            SiteHttpResponse(
                code = 200,
                finalUrl = request.url,
                body = (pages[request.url] ?: error("Unexpected URL: ${request.url}")).toByteArray(),
            )
    }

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
    fun rankingHtmlAndRoutePlannerRunThroughNativeParsers() = runTest {
        val html = """
            <html><body><div class="rankpage_box">
              <div class="rank_d_list">
                <div class="rank_d_book_img"><a href="/novel/42.html"><img src="https://www.linovelib.com/files/article/image/0/42/42s.jpg"></a></div>
                <div class="rank_d_book_intro">
                  <div class="rank_d_b_name"><a href="/novel/42.html">武装测试轻小说</a></div>
                  <div class="rank_d_b_cate"><a>测试作者</a>|<a>测试文库</a>|<a>完结</a></div>
                  <div class="rank_d_b_info">简介</div>
                </div>
              </div>
            </div></body></html>
        """.trimIndent()
        val plugin = LinovelibSitePlugin(StubHttp(mapOf("$base/top/lastupdate/1.html" to html)))

        armed {
            val route = plugin.nativeTopRequest(FeedRequest(SiteId.LINOVELIB, section = "allvisit", sort = FeedSort.VIEWS_MONTH, page = 2))
            assertEquals("/top/monthvisit/2.html", route?.path)

            val page = plugin.feedSource.loadFeed(FeedRequest(SiteId.LINOVELIB, page = 1))
            assertEquals(listOf("42"), page.items.map { it.id })
            assertEquals("武装测试轻小说", page.items.single().title)
            assertEquals("测试文库", page.items.single().extra["filter.文库"])
            assertEquals("已完结", page.items.single().extra["status"])
        }
    }

    @Test
    fun malformedRankingHtmlRefusesKotlinFallbackWhenArmed() = runTest {
        armed {
            assertThrows(IllegalStateException::class.java) {
                LinovelibParsers.parseTopPage("<html>broken</html>", 1)
            }
        }
    }
}
