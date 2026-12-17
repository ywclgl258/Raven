package com.raven.app.core.sitespi

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SitePageUrlsTest {

    private val descriptor = SiteDescriptor(
        id = SiteId("route-test"),
        displayName = "RouteTest",
        primaryKind = MediaKind.VIDEO,
        defaultHost = "site.test",
    )

    private class TestRoutes(
        descriptor: SiteDescriptor,
        var feedUrlOverride: String? = null,
    ) : SitePageRoutes(descriptor) {
        override fun feedUrl(request: FeedRequest): String {
            feedUrlOverride?.let { return it }
            val base = "${descriptor.baseUrl}/list"
            val params = buildList {
                request.query?.let { add("q=${HtmlUrlCleaner.encodeQueryParam(it)}") }
                if (request.page > 1) add("page=${request.page}")
            }
            return if (params.isEmpty()) base else "$base?${params.joinToString("&")}"
        }

        override fun parse(uri: URI): ResolvedLink? {
            if (uri.rawPath != "/list") return null
            val pairs = HtmlUrlCleaner.parseQueryPairs(uri.rawQuery)
            val query = pairs.firstOrNull { it.first == "q" }?.second
            val page = pairs.firstOrNull { it.first == "page" }?.second?.toIntOrNull() ?: 1
            return ResolvedLink.Feed(FeedRequest(siteId = descriptor.id, query = query, page = page))
        }
    }

    @Test
    fun requireFeedUrlNormalizesSameHostHttpAndRejectsMalformedRoutes() {
        val routes = TestRoutes(descriptor)
        val request = FeedRequest(siteId = descriptor.id, query = "hello world", page = 2)
        assertEquals("https://site.test/list?q=hello+world&page=2", routes.requireFeedUrl(request))

        routes.feedUrlOverride = "http://site.test/list?page=2"
        assertEquals("https://site.test/list?page=2", routes.requireFeedUrl(request))

        routes.feedUrlOverride = "http://evil.test/list?page=2"
        assertThrows(SiteException.Unsupported::class.java) { routes.requireFeedUrl(request) }

        routes.feedUrlOverride = "javascript:alert(1)"
        assertThrows(SiteException.Unsupported::class.java) { routes.requireFeedUrl(request) }

        routes.feedUrlOverride = "https://site.test/list/../other"
        assertThrows(SiteException.Unsupported::class.java) { routes.requireFeedUrl(request) }
    }

    @Test
    fun requireFeedUrlTruncatesSuperLongQuerySafely() {
        val routes = TestRoutes(descriptor)
        val request = FeedRequest(siteId = descriptor.id, query = "a".repeat(5000))
        val url = routes.requireFeedUrl(request)

        assertTrue(url.length <= UrlSanitizer.MAX_URL_LENGTH)
        assertTrue(url.startsWith("https://site.test/list?q="))
        assertTrue(routes.resolve(url) is ResolvedLink.Feed)
    }

    @Test
    fun lastPageAcceptsSameHostHttpPaginationLinks() {
        val routes = TestRoutes(descriptor)
        val request = FeedRequest(siteId = descriptor.id)
        val links = listOf(
            "https://site.test/list?page=2",
            "http://site.test/list?page=5",
            "http://evil.test/list?page=99",
            "http://site.test/list?page=3",
        )
        assertEquals(5, routes.lastPage(links, request))
    }
}
