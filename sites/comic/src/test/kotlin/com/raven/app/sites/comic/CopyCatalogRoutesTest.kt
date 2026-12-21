package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse
import java.net.URI
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyCatalogRoutesTest {
    private fun client(response: (URI) -> String) = FakeHttpClientAdapter { req ->
        val uri = URI(req.url)
        val body = if (uri.path.contains("/system/")) """{"results":{}}""" else response(uri)
        SiteHttpResponse(200, req.url, body = body.toByteArray())
    }

    private fun FakeHttpClientAdapter.catalogUrls() =
        recordedRequests.map { URI(it.url) }.filterNot { it.path.contains("/system/") }

    @Test
    fun `home preview continues from raw update rows and ends without duplicates`() = runTest {
        val http = client { url ->
            assertTrue(url.host in CopyHotApiSupport.COPY_API_HOSTS)
            when (url.path) {
                "/api/v3/h5/homeIndex2" -> {
                    assertEquals("platform=3", url.query)
                    """{"results":{"banners":[{"type":2,"comic":{"name":"Ad","path_word":"ad"}}],
                        "newComics":[{"comic":{"name":"One","path_word":"one"}},null,{"name":"Two","path_word":"two"}]}}"""
                }
                "/api/v3/update/newest" -> when (url.query) {
                    "date=&limit=21&offset=3&platform=3" ->
                        """{"results":{"total":6,"offset":3,"list":[{},{"comic":{"name":"Three","path_word":"three"}}]}}"""
                    "date=&limit=21&offset=5&platform=3" ->
                        """{"results":{"total":6,"offset":5,"list":[{"name":"Four","path_word":"four"}]}}"""
                    else -> error("unexpected update query")
                }
                else -> error("unexpected path")
            }
        }
        val source = MangacopySitePlugin(http).feedSource
        val home = source.loadHome()
        assertTrue(home.heroItems.isEmpty())
        assertEquals(1, http.catalogUrls().size)
        val first = requireNotNull(home.primaryFeedPage)
        val request = requireNotNull(home.primaryFeedRequest)
        val second = source.loadFeed(request.copy(page = 2, cursor = first.nextCursor))
        val last = source.loadFeed(request.copy(page = 3, cursor = second.nextCursor))
        assertEquals(listOf("one", "two", "three", "four"), (first.items + second.items + last.items).map { it.id })
        assertFalse(last.hasMore)
        assertEquals(3, http.catalogUrls().size)
    }

    @Test
    fun `invalid home uses one legacy list and keeps its cursor on that route`() = runTest {
        val http = client { url ->
            when (url.path) {
                "/api/v3/h5/homeIndex2" -> "error"
                "/api/v3/comics" -> {
                    assertTrue(url.query.contains("ordering=-datetime_updated"))
                    if (url.query.contains("offset=0")) {
                        """{"results":{"total":2,"offset":0,"list":[{"name":"One","path_word":"one"}]}}"""
                    } else {
                        assertTrue(url.query.contains("offset=1"))
                        """{"results":{"total":2,"offset":1,"list":[{"name":"Two","path_word":"two"}]}}"""
                    }
                }
                else -> error("unexpected path")
            }
        }
        val source = MangacopySitePlugin(http).feedSource
        val home = source.loadHome()
        val first = requireNotNull(home.primaryFeedPage)
        assertEquals("one", first.items.single().id)
        val second = source.loadFeed(requireNotNull(home.primaryFeedRequest).copy(page = 2, cursor = first.nextCursor))
        assertEquals("two", second.items.single().id)
        assertFalse(second.hasMore)
        assertEquals(4, http.catalogUrls().size)
    }

    @Test
    fun `ordinary list uses popularity by default and respects an explicit sort`() = runTest {
        val http = client { """{"results":{"total":0,"list":[]}}""" }
        val source = MangacopySitePlugin(http).feedSource
        source.loadFeed(FeedRequest(SiteId.MANGACOPY))
        source.loadFeed(FeedRequest(SiteId.MANGACOPY, sort = FeedSort.NEWEST, page = 2))
        val urls = http.catalogUrls()
        assertTrue(urls.all { it.path == "/api/v3/comics" })
        assertEquals("free_type=1&limit=21&offset=0&ordering=-popular&platform=3", urls.first().query)
        assertEquals("free_type=1&limit=21&offset=21&ordering=-datetime_updated&platform=3", urls.last().query)
    }
}
