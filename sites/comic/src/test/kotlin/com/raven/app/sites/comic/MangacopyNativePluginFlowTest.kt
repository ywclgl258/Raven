package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Plugin-level `raw_response_to_complete_result` flows for CopyManga with the legacy
 * Kotlin extraction armed as forbidden. HTTP fixtures stand in for the live API; every
 * request the plugin makes and every decoded result is asserted here.
 */
class MangacopyNativePluginFlowTest {
    private fun jsonResp(req: SiteHttpRequest, body: String, httpCode: Int = 200): SiteHttpResponse =
        FakeHttpClientAdapter.htmlResponse(
            url = req.url,
            html = body,
            code = httpCode,
            headers = mapOf("Content-Type" to listOf("application/json")),
        )

    private fun armLegacyForbidden() {
        assumeTrue(RustParsers.load())
        assertTrue("native contract must be available", RustContract.handshake())
        RustContract.setLegacyForbidden(true)
    }

    private fun stubMangacopyApi(http: FakeHttpClientAdapter) {
        http.onMatch({ req -> req.url.contains("/api/v3/system/network2") }) { req ->
            jsonResp(req, """{"code":200,"results":{"api":[["api.copy202601.com"]]}}""")
        }
        http.onMatch({ req -> req.url.contains("/api/v3/system/appVersion/last") }) { req ->
            jsonResp(req, """{"code":200,"results":{"version":"3.1.1"}}""")
        }
        http.onMatch({ req -> req.url.contains("/api/v3/h5/homeIndex2") }) { req ->
            jsonResp(
                req,
                """
                {"code":200,"results":{
                  "banners":[{"type":1,"comic":{"name":"BannerOne","path_word":"banner-one","cover":"https://img.example.com/b.jpg"}}],
                  "recComics":{"list":[{"comic":{"name":"RecOne","path_word":"rec-one","cover":"https://img.example.com/r.jpg"}}]},
                  "newComics":[{"name":"NewestOne","path_word":"newest-one","cover":"https://img.example.com/n.jpg"}],
                  "finishComics":{"list":[{"name":"FinOne","path_word":"fin-one","cover":"https://img.example.com/f.jpg"}]}
                }}
                """.trimIndent(),
            )
        }
        http.onMatch({ req -> req.url.contains("/api/v3/update/newest") || req.url.contains("/api/v3/comics") }) { req ->
            val offset = Regex("""[?&]offset=(\d+)""").find(req.url)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            jsonResp(
                req,
                """{"code":200,"results":{"total":50,"offset":$offset,"list":[
                  {"name":"NewestComic","path_word":"newest-comic","cover":"https://img.example.com/n.jpg",
                   "author":[{"name":"AuthorA","path_word":"author-a"}]}]}}""",
            )
        }
        http.onMatch({ req -> req.url.contains("/api/v3/search/comic") }) { req ->
            jsonResp(
                req,
                """{"code":200,"results":{"total":1,"list":[{"name":"Probe","path_word":"probe-work","author":[{"name":"Tester","path_word":"tester"}]}]}}""",
            )
        }
        http.onMatch({ req -> req.url.contains("/api/v3/comic2/demo-work") }) { req ->
            jsonResp(
                req,
                """
                {"code":200,"results":{
                  "comic":{"name":"DemoWork","path_word":"demo-work","cover":"https://img.example.com/demo.jpg",
                    "brief":"Copy brief","author":[{"name":"Tester","path_word":"tester"}],
                    "theme":[{"name":"奇幻","path_word":"qihuan"}],"status":{"display":"连载中"}},
                  "groups":{"default":{"name":"默认","path_word":"default"}}
                }}
                """.trimIndent(),
            )
        }
        http.onMatch({ req -> req.url.contains("/api/v3/comic/demo-work/chapter2/ch-1") }) { req ->
            jsonResp(
                req,
                """
                {"code":200,"results":{"comic":{"name":"DemoWork","path_word":"demo-work","cover":"https://img.example.com/demo.jpg"},
                  "chapter":{"uuid":"ch-1","name":"第1话","words":[2,0,1],
                    "contents":[{"url":"https://img.example.com/p2.jpg"},{"url":"https://img.example.com/p0.jpg"},{"url":"https://img.example.com/p1.jpg"}]}}}
                """.trimIndent(),
            )
        }
    }

    @Test
    fun homeAuthorSearchDetailAndChapterImagesRunWithLegacyForbidden() = runTest {
        val http = FakeHttpClientAdapter()
        stubMangacopyApi(http)
        val plugin = MangacopySitePlugin(http, InMemorySiteSessionStore())
        armLegacyForbidden()
        try {
            val home = plugin.feedSource.loadHome()
            assertEquals("banner-one", home.heroItems.first().id)
            val ids = home.sections.map { it.id }
            assertTrue("sections=$ids", "recs" in ids && "latest" in ids && "finish" in ids)
            assertEquals("newest-one", home.sections.first { it.id == "latest" }.items.single().id)
            assertEquals("update/newest:1", home.primaryFeedPage?.nextCursor)

            val authorSearch = plugin.searchSource.search(
                FeedRequest(siteId = SiteId.MANGACOPY, query = "Tester", scope = SearchScope.AUTHOR),
            )
            assertEquals("newest-comic", authorSearch.items.single().id)

            val detail = plugin.gallerySource.loadGalleryDetail(
                "https://www.mangacopy.com/comic/demo-work/chapter/ch-1",
            )
            assertTrue(detail.item.title.startsWith("DemoWork"))
            assertTrue(detail.item.id.startsWith("demo-work"))
            assertEquals(
                listOf(
                    "https://img.example.com/p0.jpg",
                    "https://img.example.com/p1.jpg",
                    "https://img.example.com/p2.jpg",
                ),
                detail.pages.map { it.imageUrl },
            )

            // Request contract: method, path, and query parameters the flows actually used.
            val requests = http.recordedRequests
            assertTrue(requests.isNotEmpty())
            assertTrue(requests.all { it.method == SiteHttpMethod.GET })
            val urls = requests.map { it.url }
            assertTrue(urls.any { it.contains("/api/v3/h5/homeIndex2") && it.contains("platform=3") })
            assertTrue(urls.any { it.contains("/api/v3/search/comic") && it.contains("q_type=author") })
            assertTrue(urls.any { it.contains("/api/v3/comics") && it.contains("author=tester") })
            assertTrue(urls.any { it.contains("/api/v3/comic2/demo-work") && it.contains("platform=3") })
            assertTrue(urls.any { it.contains("/api/v3/comic/demo-work/chapter2/ch-1") && it.contains("platform=3") })
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    @Test
    fun feedListPaginationUsesNativeRouteAndCursorWithLegacyForbidden() = runTest {
        val http = FakeHttpClientAdapter()
        stubMangacopyApi(http)
        val plugin = MangacopySitePlugin(http, InMemorySiteSessionStore())
        armLegacyForbidden()
        try {
            val first = plugin.feedSource.loadFeed(
                FeedRequest(siteId = SiteId.MANGACOPY, section = "latest", page = 1),
            )
            assertEquals("newest-comic", first.items.single().id)
            assertEquals(50, first.totalCount)
            assertEquals(true, first.hasMore)
            assertEquals(2, first.nextPage)
            assertEquals("update/newest:1", first.nextCursor)

            val second = plugin.feedSource.loadFeed(
                FeedRequest(siteId = SiteId.MANGACOPY, section = "latest", page = 2, cursor = first.nextCursor),
            )
            assertEquals(3, second.nextPage)
            assertEquals("update/newest:2", second.nextCursor)
            val offsets = http.recordedRequests
                .filter { it.url.contains("/api/v3/update/newest") }
                .map { Regex("""[?&]offset=(\d+)""").find(it.url)?.groupValues?.get(1)?.toInt() }
            assertEquals(listOf(0, 1), offsets)
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    @Test
    fun challengeAndLoginExpirySurfaceTypedErrorsWithLegacyForbidden() = runTest {
        for ((code, challenge) in listOf(210 to true, 401 to false)) {
            val http = FakeHttpClientAdapter()
            http.onMatch({ req -> req.url.contains("/api/v3/h5/homeIndex2") }) { req ->
                jsonResp(req, """{"code":$code,"message":"typed error","results":{}}""")
            }
            val plugin = MangacopySitePlugin(http, InMemorySiteSessionStore())
            armLegacyForbidden()
            try {
                val error = try {
                    plugin.feedSource.loadHome()
                    fail("expected a typed SiteException for code $code")
                    throw AssertionError()
                } catch (e: SiteException) {
                    e
                }
                if (challenge) {
                    assertTrue("code=$code error=$error", error is SiteException.Forbidden && error.isChallenge)
                } else {
                    assertTrue("code=$code error=$error", error is SiteException.AuthRequired)
                }
            } finally {
                RustContract.setLegacyForbidden(false)
            }
        }
    }

    @Test
    fun galleryDetailSurfacesATypedErrorWhenTheComicResponseIsMalformed() = runTest {
        val http = FakeHttpClientAdapter()
        stubMangacopyApi(http)
        http.onMatch({ req -> req.url.contains("/api/v3/comic2/demo-work") }) { req ->
            SiteHttpResponse(code = 200, finalUrl = req.url, body = "not-json".toByteArray())
        }
        val plugin = MangacopySitePlugin(http, InMemorySiteSessionStore())
        val error = runCatching {
            plugin.gallerySource.loadGalleryDetail("https://www.mangacopy.com/comic/demo-work")
        }.exceptionOrNull()
        assertTrue("expected typed Network error, got $error", error is SiteException.Network)
        assertTrue(http.recordedRequests.any { it.url.contains("/api/v3/comic2/demo-work") })
    }

    @Test
    fun chapterImageListIsCachedWithinTheTtlAndBypassedByForceReloadOrExpiry() = runTest {
        var now = 1_000L
        val http = FakeHttpClientAdapter()
        stubMangacopyApi(http)
        val plugin = MangacopySitePlugin(http, InMemorySiteSessionStore()) { now }
        val pageUrl = "https://www.mangacopy.com/comic/demo-work/chapter/ch-1#1"
        fun chapterRequests() = http.recordedRequests.count { it.url.contains("/api/v3/comic/demo-work/chapter2/ch-1") }

        val first = plugin.gallerySource.resolvePageImage(pageUrl, preferOriginal = false, forceReload = false)
        assertTrue(first.imageUrl.isNotBlank())
        val afterFirst = chapterRequests()
        assertEquals(1, afterFirst)

        // A second read inside the TTL is served from the chapter image cache.
        val cached = plugin.gallerySource.resolvePageImage(pageUrl, preferOriginal = false, forceReload = false)
        assertEquals(first.imageUrl, cached.imageUrl)
        assertEquals(afterFirst, chapterRequests())

        // forceReload bypasses the cache.
        plugin.gallerySource.resolvePageImage(pageUrl, preferOriginal = false, forceReload = true)
        assertEquals(afterFirst + 1, chapterRequests())

        // After the 30-minute TTL the entry expires and the next read fetches again.
        now += 30 * 60 * 1_000L + 1
        plugin.gallerySource.resolvePageImage(pageUrl, preferOriginal = false, forceReload = false)
        assertEquals(afterFirst + 2, chapterRequests())
    }

    @Test
    fun homeRefetchesUncachedWhenACachedHomeReplyIsNotAJsonObject() = runTest {
        val http = FakeHttpClientAdapter()
        stubMangacopyApi(http)
        http.onMatch({ req -> req.url.contains("/api/v3/h5/homeIndex2") && req.allowCache }) { req ->
            SiteHttpResponse(code = 200, finalUrl = req.url, body = "cached-error".toByteArray(), fromCache = true)
        }
        http.onMatch({ req -> req.url.contains("/api/v3/h5/homeIndex2") && !req.allowCache }) { req ->
            jsonResp(
                req,
                """
                {"code":200,"results":{
                  "banners":[{"type":1,"comic":{"name":"FreshBanner","path_word":"fresh-banner","cover":"https://img.example.com/fb.jpg"}}],
                  "recComics":{"list":[]},
                  "newComics":[],
                  "finishComics":{"list":[]}
                }}
                """.trimIndent(),
            )
        }
        val plugin = MangacopySitePlugin(http, InMemorySiteSessionStore())
        val home = plugin.feedSource.loadHome()
        assertEquals("fresh-banner", home.heroItems.first().id)
        val homeRequests = http.recordedRequests.filter { it.url.contains("/api/v3/h5/homeIndex2") }
        assertEquals(listOf(true, false), homeRequests.map { it.allowCache })
        assertEquals(1, homeRequests.distinctBy { it.url }.size)
    }
}
