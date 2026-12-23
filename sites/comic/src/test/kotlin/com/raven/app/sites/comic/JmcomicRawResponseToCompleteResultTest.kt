package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for JMComic under armed native mode.
 */
class JmcomicRawResponseToCompleteResultTest {
    private val host = "jmcomic-zzz.one"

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
        val http = FakeHttpClientAdapter().apply {
            onUrlText("https://$host/albums?o=mr", jmCatalogueHtml(host))
        }
        val plugin = JmcomicSitePlugin(http)

        armed {
            val page = plugin.feedSource.loadFeed(FeedRequest(SiteId.JMCOMIC, page = 1))
            assertTrue("expected non-empty native feed items", page.items.isNotEmpty())
            assertEquals("JM Sample Album", page.items.first().title)
        }
    }

    @Test
    fun routePlannerBuildsFeedUrlsWithoutKotlinFallback() = runTest {
        val plugin = JmcomicSitePlugin(FakeHttpClientAdapter())

        armed {
            val htmlParser = JmcomicHtmlParser(
                descriptor = JmcomicSitePlugin.DESCRIPTOR,
                parseIdentity = { null },
                parseFeedLink = { null },
                validateMediaUrl = { _, raw -> ComicUrl.parse(raw) },
                canonicalResourceUrl = { "https://$host/${it.kind}/${it.id}" },
                buildPageUrl = { p, n -> "$p?page=$n" },
            )
            assertThrows(IllegalStateException::class.java) {
                htmlParser.nativeFeed(
                    JmPublicPage("<html>broken</html>", "https://$host/albums?o=mr"),
                    FeedRequest(SiteId.JMCOMIC, page = 1),
                    "最新",
                )
            }
        }
    }
}
