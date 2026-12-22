package com.raven.app.sites.novel

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import java.net.URI
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Plugin-level `raw_response_to_complete_result` flows for CopyManga light novel with the
 * legacy Kotlin extraction armed as forbidden.
 */
class CopynovelNativePluginFlowTest {
    private class RecordingHttp(
        private val handler: (SiteHttpRequest) -> SiteHttpResponse,
    ) : HttpClientAdapter {
        val requests = mutableListOf<SiteHttpRequest>()
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            return handler(request)
        }
    }

    private fun jsonResp(url: String, resultsJson: String, code: Int = 200): SiteHttpResponse =
        SiteHttpResponse(
            code = 200,
            finalUrl = url,
            body = """{"code":$code,"message":"ok","results":$resultsJson}""".toByteArray(),
        )

    private fun bookJson(pathWord: String = "overlord", name: String = "不死者之王"): String =
        """{"path_word":"$pathWord","uuid":"uuid-$pathWord","name":"$name","cover":"https://hi77-overseas.mangafunb.fun/cover.jpg.328x422.jpg","brief":"简介内容","popular":9500,"datetime_updated":"2026-11-01","status":{"value":0,"display":"连载中"},"region":{"value":0,"display":"日本"},"author":[{"name":"丸山くがね","path_word":"maruyama"}],"theme":[{"name":"奇幻","path_word":"qihuan"}]}"""

    private fun volumeJson(id: String = "7"): String =
        """{"id":"$id","name":"第七卷 冒险者","prev":"6","next":"8","txt_addr":"https://cdn.example.invalid/vol7.txt","txt_encoding":"UTF-8","contents":[{"name":"第七卷 冒险者 序章","content_type":1,"start_lines":1,"end_lines":4},{"name":"卷首彩插","content_type":2,"content":"https://cdn.example.invalid/p1.jpg"},{"name":"插图二","content_type":2,"content":"https://cdn.example.invalid/p2.jpg"},{"name":"第一章","content_type":1,"start_lines":4,"end_lines":6}]}"""

    private fun armLegacyForbidden() {
        assumeTrue(RustParsers.load())
        assertTrue("native contract must be available", RustContract.handshake())
        RustContract.setLegacyForbidden(true)
    }

    @Test
    fun homeAndSearchRunWithLegacyForbidden() = runTest {
        val http = RecordingHttp { req ->
            val path = URI(req.url).rawPath
            when (path) {
                "/api/v3/books" -> jsonResp(req.url, """{"list":[${bookJson()}],"total":20,"limit":18,"offset":0}""")
                "/api/v3/search/books" -> jsonResp(req.url, """{"list":[${bookJson("rezero", "Re:Zero")}],"total":1,"limit":18,"offset":0}""")
                "/api/v3/theme/book/count" -> jsonResp(req.url, """{"list":[],"total":0,"limit":500,"offset":0}""")
                else -> jsonResp(req.url, """{"api":[],"version":"3.1.1"}""")
            }
        }
        val plugin = CopynovelSitePlugin(http, InMemorySiteSessionStore()) { 1_700_000_000_000L }
        armLegacyForbidden()
        try {
            val home = plugin.feedSource.loadHome(ComicLanguage.ALL)
            assertEquals("overlord", home.heroItems.first().id)
            assertEquals("不死者之王", home.heroItems.first().title)
            assertEquals("https://hi77-overseas.mangafunb.fun/cover.jpg", home.heroItems.first().coverUrl)
            assertEquals(2, home.sections.size)

            val search = plugin.searchSource.search(
                FeedRequest(siteId = SiteId.COPYNOVEL, query = "Re"),
            )
            assertEquals("rezero", search.items.single().id)
            assertEquals("Re:Zero", search.items.single().title)

            val booksRequests = http.requests.filter { URI(it.url).rawPath == "/api/v3/books" }
            assertTrue(booksRequests.isNotEmpty())
            assertTrue(booksRequests.all { it.url.contains("ordering=") && it.url.contains("limit=18") && it.url.contains("offset=0") })
            assertTrue(http.requests.any { URI(it.url).rawPath == "/api/v3/search/books" && it.url.contains("q=Re") })
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    @Test
    fun detailAndVolumeChaptersRunWithLegacyForbidden() = runTest {
        val http = RecordingHttp { req ->
            val path = URI(req.url).rawPath
            when (path) {
                "/api/v3/book/overlord" -> jsonResp(req.url, """{"book":${bookJson()}}""")
                "/api/v3/book/overlord/volumes" -> jsonResp(req.url, """{"list":[{"id":"7","name":"第七卷 冒险者","contents":[]}]}""")
                "/api/v3/book/overlord/volume/7" -> jsonResp(
                    req.url,
                    """{"is_lock":false,"is_login":true,"is_vip":false,"book":${bookJson()},"volume":${volumeJson()}}""",
                )
                else -> jsonResp(req.url, "{}")
            }
        }
        val plugin = CopynovelSitePlugin(http, InMemorySiteSessionStore()) { 1_700_000_000_000L }
        armLegacyForbidden()
        try {
            val detail = plugin.novelSource.loadNovelDetail("https://www.mangacopy.com/book/overlord")
            assertEquals("overlord", detail.item.id)
            assertEquals("不死者之王", detail.item.title)
            assertEquals("简介内容", detail.description)
            assertEquals("连载中", detail.statusLabel)
            assertEquals("日本", detail.imprint)
            assertEquals(1, detail.volumes.size)
            assertTrue(detail.volumes.single().lazyChapters)
            assertTrue(detail.volumes.single().chapters.isEmpty())

            val chapters = plugin.novelSource.loadVolumeChapters(detail.volumes.single().detailUrl)
            assertEquals(listOf("7-e0", "7-e1", "7-e3"), chapters.map { it.id })
            assertEquals("序章", chapters[0].title)
            assertEquals("插图 (2P)", chapters[1].title)
            assertEquals("第一章", chapters[2].title)

            val paths = http.requests.map { URI(it.url).rawPath }
            assertTrue("/api/v3/book/overlord" in paths)
            assertTrue("/api/v3/book/overlord/volumes" in paths)
            assertTrue("/api/v3/book/overlord/volume/7" in paths)
            assertTrue("volume listing must not fetch the CDN text", http.requests.none { it.url.contains("cdn.example.invalid") })
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    @Test
    fun expiredLoginIsATypedAuthErrorWithLegacyForbidden() = runTest {
        val http = RecordingHttp { req ->
            jsonResp(req.url, "{}", code = 401)
        }
        val plugin = CopynovelSitePlugin(http, InMemorySiteSessionStore())
        armLegacyForbidden()
        try {
            val error = try {
                plugin.novelSource.loadNovelDetail("https://www.mangacopy.com/book/overlord")
                null
            } catch (e: SiteException) {
                e
            }
            assertTrue("expected AuthRequired but got $error", error is SiteException.AuthRequired)
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }
}
