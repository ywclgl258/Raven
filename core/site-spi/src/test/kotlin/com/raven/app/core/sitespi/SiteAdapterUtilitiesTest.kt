package com.raven.app.core.sitespi

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteAdapterUtilitiesTest {

    @Test
    fun offsetPagesPreserveServerTotalsAndSiteSpecificEmptyPageRules() {
        val search = offsetFeedPage(emptyList(), 2, 30, 80, "search")
        assertEquals(3, search.nextPage)
        assertEquals(80, search.totalCount)
        assertNull(search.totalPages)
        assertFalse(offsetFeedPage(emptyList(), 2, 30, 80, "rank", stopOnEmpty = true).hasMore)
        assertFalse(offsetFeedPage(emptyList(), 2, 80, 80, "last").hasMore)
        assertNull(offsetFeedPage(emptyList(), Int.MAX_VALUE, 0, 80, "last").nextPage)
    }

    @Test
    fun loginCookieHeadersPreserveEachHandshakesWireFormat() {
        val cookies = linkedMapOf(" sid " to " value ", "empty" to "")
        assertEquals("sid=value; empty=", cookieRequestHeaders(cookies)["Cookie"])
        assertEquals(" sid = value ; empty=", cookieRequestHeaders(cookies, preserveStoredPairs = true)["Cookie"])
        assertTrue(cookieRequestHeaders(emptyMap()).isEmpty())
        assertTrue(cookieRequestHeaders(emptyMap(), preserveStoredPairs = true).isEmpty())
    }

    @Test
    fun orderedQueryPairsSupportFirstLastAndAllValuePolicies() {
        val pairs = HtmlUrlCleaner.parseQueryPairs("tag=a+b&tag=a%2Bb&&flag&empty=&=v&v=x%26y=z&bad=%ZZ")
        assertEquals(
            listOf("tag" to "a b", "tag" to "a+b", "flag" to "", "empty" to "", "" to "v", "v" to "x&y=z", "bad" to "%ZZ"),
            pairs,
        )
        assertEquals("a b", pairs.first { it.first == "tag" }.second)
        assertEquals("a+b", pairs.toMap()["tag"])
        assertEquals(listOf("a b", "a+b"), pairs.groupBy({ it.first }, { it.second })["tag"])
        assertTrue(HtmlUrlCleaner.parseQueryPairs(null).isEmpty())
    }

    @Test
    fun pathSegmentsPreservePlusAndDecodeEscapedSeparatorsOnce() {
        assertEquals(
            listOf("a+b", "c/d", "e f", "%2F", "中", "bad+%ZZ"),
            HtmlUrlCleaner.decodePathSegments("/a+b//c%2Fd/e%20f/%252F/%E4%B8%AD/bad+%ZZ/"),
        )
        assertTrue(HtmlUrlCleaner.decodePathSegments(null).isEmpty())
    }

    @Test
    fun paginationKeepsUpstreamContinuationEvenForAnEmptyFilteredPage() {
        val page = numberedFeedPage(emptyList(), page = 2, lastPage = 3, title = "Feed", fromCache = true)
        assertEquals(3, page.totalPages)
        assertEquals(3, page.nextPage)
        assertTrue(page.hasMore)
        assertTrue(page.fromCache)
        assertEquals("Feed", page.title)
        val last = numberedFeedPage(emptyList(), page = 5, lastPage = 2)
        assertEquals(5, last.totalPages)
        assertNull(last.nextPage)
        assertFalse(last.hasMore)
        assertEquals(1, numberedFeedPage(emptyList(), page = -1, lastPage = null).totalPages)
        assertNull(numberedFeedPage(emptyList(), Int.MAX_VALUE, Int.MAX_VALUE).nextPage)
    }

    @Test
    fun offsetsAndPageLinksRetainOneBasedInputAndRawQuery() {
        assertEquals(0L, pageOffset(0, 30))
        assertEquals(60L, pageOffset(3, 30))
        assertEquals(4_294_967_292L, pageOffset(Int.MAX_VALUE, 2))
        assertThrows(IllegalArgumentException::class.java) { pageOffset(1, 0) }
        val base = "/items?tag=a%2Bb&tag=x#top"
        assertEquals(base, appendPageQuery(base, 1))
        assertEquals("/items?tag=a%2Bb&tag=x&page=3#top", appendPageQuery(base, 3))
        assertEquals("/items?page=3#top?x", appendPageQuery("/items#top?x", 3))
        assertEquals("/items?page=3", appendPageQuery("/items?", 3))
        assertEquals("/items?page=3", appendPageQuery("/items?page=2", 3))
        assertEquals("/items?page=3#top", appendPageQuery("/items?page=2#top", 3))
        assertEquals("/items?page=3&tag=a%2Bb&tag=x", appendPageQuery("/items?page=2&tag=a%2Bb&tag=x", 3))
        assertEquals("/items?tag=x&page=3", appendPageQuery("/items?tag=x&page=2&page=4", 3))
        assertEquals("/items", appendPageQuery("/items?page=2", 1))
        assertEquals("/items?tag=a%2Bb&tag=x", appendPageQuery("/items?page=2&tag=a%2Bb&tag=x", 1))
        assertEquals("/items#top", appendPageQuery("/items?page=2#top", 1))
    }

    @Test
    fun documentRequestsRetainOverridesAndCookieProbesStayIsolated() = runTest {
        val requests = mutableListOf<SiteHttpRequest>()
        val client = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                requests += request
                return SiteHttpResponse(200, request.url)
            }
        }
        val descriptor = SiteDescriptor(SiteId.of("fixture"), "Fixture", primaryKind = MediaKind.COMIC, defaultHost = "site.test")
        val url = descriptor.baseUrl + "/list"
        client.getHtmlPage(url, descriptor)
        val standard = requests.last()
        assertEquals(SiteHttpMethod.GET, standard.method)
        assertEquals(SiteRequestKind.PAGE, standard.kind)
        assertEquals(descriptor.id, standard.siteId)
        assertEquals(mapOf(
            "Referer" to "https://site.test/",
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8",
        ), standard.headers)
        assertTrue(standard.allowCache)
        client.getHtmlPage(url, descriptor, acceptLanguage = "zh-TW", userAgent = "desktop", allowCache = false)
        assertEquals("desktop", requests.last().headers["User-Agent"])
        assertEquals("zh-TW", requests.last().headers["Accept-Language"])
        assertFalse(requests.last().allowCache)
        client.probeWithCookies(
            url,
            cookies = linkedMapOf("sid" to "", " " to "ignore", "pref" to "v=x"),
            siteId = descriptor.id,
            headers = linkedMapOf("Cookie" to "stale=1", "cOoKiE" to "stale=2", "Referer" to url),
        )
        val probe = requests.last()
        assertEquals(mapOf("Referer" to url, "Cookie" to "sid=; pref=v=x"), probe.headers)
        assertEquals(RequestSessionScope.ISOLATED, probe.sessionScope)
        assertFalse(probe.allowCookies)
        assertFalse(probe.allowCache)
        assertFalse(probe.allowRetry)
        client.postForm(url, mapOf("a/b" to "x + &"))
        assertEquals("a%2Fb=x+%2B+%26", requests.last().body?.decodeToString())
    }
}
