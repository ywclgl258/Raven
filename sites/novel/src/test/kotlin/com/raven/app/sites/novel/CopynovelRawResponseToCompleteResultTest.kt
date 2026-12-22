package com.raven.app.sites.novel

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.offsetFeedPage
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for the CopyManga light-novel (`copynovel`) pipeline.
 *
 * Raw JSON responses go straight into the native parsers and are compared with the Kotlin
 * contract. The forbid-legacy mode is armed for the whole body: an operation the native
 * core cannot answer throws instead of silently falling back to the Kotlin extractor.
 */
class CopynovelRawResponseToCompleteResultTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun obj(raw: String): JsonObject = json.parseToJsonElement(raw).jsonObject

    private fun withLegacyForbidden(block: () -> Unit) {
        assumeTrue(RustParsers.load())
        assertTrue("native contract must be available", RustContract.handshake())
        RustContract.setLegacyForbidden(true)
        try {
            block()
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }

    private fun expectedCatalog(body: String, page: Int, requestedOffset: Long, title: String) =
        obj(body).safeObject("results")!!.let { results ->
            val rows = results.safeArray("list").orEmpty()
            val items = rows.mapNotNull { (it as? JsonObject)?.let(CopynovelParsers::parseBookSummary) }
            val total = results.safeInt("total") ?: 0
            offsetFeedPage(items, page, results.safeInt("offset")?.toLong() ?: requestedOffset, total, title)
        }

    @Test
    fun catalogResponseBecomesTheSameFeedPageAsTheKotlinFallback() {
        val body = """
            {"code":200,"results":{"total":40,"offset":18,"list":[
                {"path_word":"overlord","name":" 不死者之王 ","cover":"https://img.example.invalid/c.jpg.328x422.jpg",
                 "brief":"简介内容","popular":9500,"datetime_updated":"2026-11-01",
                 "author":[{"name":"丸山","path_word":"maruyama"}],
                 "theme":[{"name":"奇幻","path_word":"qihuan"}]},
                {"book":{"path_word":"star","name":"星海","brief":"","popular":"0"}},
                {"name":"缺路径"}
            ]}}
        """.trimIndent()
        val expected = expectedCatalog(body, page = 2, requestedOffset = 18L, title = "最近更新")
        withLegacyForbidden {
            val native = CopynovelParsers.rustBooks(body, page = 2, requestedOffset = 18L, title = "最近更新")
            assertEquals(expected, native)
            assertTrue("native catalog must decode", native != null)
            assertEquals(2, native!!.items.size)
            assertEquals(listOf("overlord", "star"), native.items.map { it.id })
            assertEquals("不死者之王", native.items.first().title)
            assertEquals("https://img.example.invalid/c.jpg", native.items.first().coverUrl)
            assertEquals(9500L, native.items.first().views)
            assertEquals("maruyama", native.items.first().author?.id)
            assertEquals("丸山", native.items.first().author?.name)
            assertEquals(listOf("qihuan"), native.items.first().tags.map { it.slug })
            assertEquals("简介内容", native.items.first().extra["summary"])
            assertEquals("https://www.mangacopy.com/book/overlord", native.items.first().url)
            assertNull(native.items.last().views)
            assertEquals(3, native.nextPage)
            assertTrue(native.hasMore)
            assertEquals(40, native.totalCount)
            assertEquals("最近更新", native.title)
        }
    }

    @Test
    fun emptyCatalogPageIsAValidEmptyList() {
        val body = """{"code":200,"results":{"total":0,"offset":0,"list":[]}}"""
        val expected = expectedCatalog(body, page = 1, requestedOffset = 0L, title = "空")
        withLegacyForbidden {
            val native = CopynovelParsers.rustBooks(body, page = 1, requestedOffset = 0L, title = "空")
            assertEquals(expected, native)
            assertTrue(native!!.items.isEmpty())
            assertEquals(0, native.totalCount)
            assertNull(native.nextPage)
        }
    }

    @Test
    fun nonSuccessAndMalformedBodiesReturnNullInsteadOfAnEmptyPage() {
        listOf(
            """{"code":210,"results":{"list":[]}}""",
            """{"code":403,"results":{"list":[]}}""",
            """{"code":"401","results":{"list":[]}}""",
            "<html>challenge</html>",
            """{"code":200,"results":{}}""",
            """{"code":200,"results":{"list":[{"unknown":"value"}]}}""",
        ).forEach { body ->
            assertNull(CopynovelParsers.rustBooks(body, 1, 0L, "最近更新"))
        }
    }

    @Test
    fun volumeDetailUsesTheNativeVolumeDecoder() {
        val results = obj(
            """
            {"book":{"path_word":"overlord","name":"不死者之王"},
             "volume":{"id":"7","name":" 第七卷 冒险者 ","prev":"","next":"8",
               "txt_addr":"https://cdn.example.invalid/vol7.txt","txt_encoding":"UTF-8",
               "contents":[
                 {"name":" 卷首彩插 ","content_type":2,"content":"https://cdn.example.invalid/p1.jpg"},
                 {"name":"序章","content_type":1,"content":"","start_lines":0,"end_lines":12}
               ]},
             "is_lock":true,"is_login":false,"is_mobile_bind":true,"is_vip":false}
            """.trimIndent(),
        )
        val expected = CopynovelModels.CopyVolumeDetail(
            bookPathWord = "overlord",
            bookName = "不死者之王",
            volume = CopynovelModels.CopyVolumeSummary(
                id = "7",
                name = "第七卷 冒险者",
                prevId = null,
                nextId = "8",
                contents = listOf(
                    CopynovelModels.CopyContentEntry("卷首彩插", 2, "https://cdn.example.invalid/p1.jpg", -1, -1),
                    CopynovelModels.CopyContentEntry("序章", 1, null, 0, 12),
                ),
            ),
            txtAddr = "https://cdn.example.invalid/vol7.txt",
            txtEncoding = "UTF-8",
            isLocked = true,
            isLoggedIn = false,
            isMobileBound = true,
            isVip = false,
            volumeJson = JsonObject(results.safeObject("volume")!!.filterKeys { it != "txt_addr" }).toString(),
        )
        withLegacyForbidden {
            assertEquals(expected, CopynovelParsers.parseVolumeDetail("fallback", results))
        }
    }

    @Test
    fun novelDetailReadsBookAndVolumesThroughTheNativeDecoder() {
        val detail = obj(
            """
            {"book":{"path_word":"overlord","name":" 不死者之王 ","cover":"https://img.example.invalid/c.jpg.328x422.jpg",
               "brief":"简介","datetime_updated":"2026-11-01","popular":9500,
               "status":{"display":"连载中"},"region":{"display":"日本"},
               "author":[{"name":"丸山","path_word":"maruyama"}],
               "theme":[{"name":"奇幻","path_word":"qihuan"}],
               "parodies":[{"name":"原作","path_word":"yuan"}]}}
            """.trimIndent(),
        )
        val volumes = obj(
            """
            {"list":[
              {"id":"6","name":"第六卷","prev":"","next":"7",
               "contents":[{"name":"序章","content_type":1,"start_lines":0,"end_lines":3}]},
              {"id":"7","name":"第七卷","prev":"6","next":"",
               "contents":[{"name":"终章","content_type":1,"start_lines":0,"end_lines":2}]}
            ]}
            """.trimIndent(),
        )
        withLegacyForbidden {
            val novel = CopynovelParsers.parseNovelDetail("overlord", detail, volumes)
            assertEquals("overlord", novel.item.id)
            assertEquals("不死者之王", novel.item.title)
            assertEquals("https://img.example.invalid/c.jpg", novel.item.coverUrl)
            assertEquals(9500L, novel.item.views)
            assertEquals("简介", novel.description)
            assertEquals("连载中", novel.statusLabel)
            assertEquals("日本", novel.imprint)
            assertEquals(listOf("丸山"), novel.authors.map { it.name })
            assertEquals(listOf("qihuan", "yuan"), novel.tags.map { it.slug })
            assertEquals(listOf("6", "7"), novel.volumes.map { it.id })
            assertEquals(2, novel.volumes.sumOf { it.chapters.size })
            assertEquals("https://www.mangacopy.com/book/overlord/volume/6", novel.volumes.first().detailUrl)
            assertEquals(false, novel.volumes.first().lazyChapters)
        }
    }

    @Test
    fun catalogRequestPlanMatchesTheKotlinContract() {
        withLegacyForbidden {
            assertEquals(
                listOf(CopynovelRequest("books", listOf("ordering" to "-datetime_updated", "limit" to "18", "offset" to "18", "theme" to "qihuan"))),
                nativeCatalogPlan(18L, "-datetime_updated", "qihuan", "", SearchScope.ALL, null),
            )
            assertEquals(
                listOf(
                    CopynovelRequest("books", listOf("ordering" to "-popular", "limit" to "18", "offset" to "0", "theme" to "qihuan", "author" to "丸山")),
                    CopynovelRequest("search/books", listOf("q" to "丸山", "q_type" to "author", "theme" to "qihuan", "limit" to "18", "offset" to "0")),
                    CopynovelRequest("search/books", listOf("q" to "丸山", "q_type" to "", "theme" to "qihuan", "limit" to "18", "offset" to "0")),
                ),
                nativeCatalogPlan(0L, "-popular", "qihuan", "丸山", SearchScope.AUTHOR, null),
            )
            assertEquals(
                listOf(
                    CopynovelRequest("books", listOf("ordering" to "-popular", "limit" to "18", "offset" to "0", "theme" to "奇幻")),
                    CopynovelRequest("search/books", listOf("q" to "奇幻", "q_type" to "", "limit" to "18", "offset" to "0")),
                ),
                nativeCatalogPlan(0L, "-popular", null, "奇幻", SearchScope.TAG, "奇幻"),
            )
        }
    }

    @Test
    fun themeDirectoryRunsTheNativeThemeCatalogThroughThePlugin() = runTest {
        val requests = mutableListOf<SiteHttpRequest>()
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                requests += request
                val body = when {
                    request.url.contains("/theme/book/count") ->
                        """{"code":200,"message":"ok","results":{"list":[{"name":"奇幻","path_word":"qihuan","count":42},{"name":"","path_word":"skip","count":1}],"total":1,"offset":0}}"""
                    else -> """{"code":200,"message":"ok","results":{"api":[],"version":"3.1.1"}}"""
                }
                return SiteHttpResponse(code = 200, finalUrl = request.url, body = body.toByteArray())
            }
        }
        assumeTrue(RustParsers.load())
        assertTrue(RustContract.handshake())
        RustContract.setLegacyForbidden(true)
        try {
            val plugin = CopynovelSitePlugin(http, InMemorySiteSessionStore()) { 1_700_000_000_000L }
            val themes = plugin.directorySource.loadDirectory("themes", page = 1)
            // A theme row keeps its slug even when the display name is blank: both engines
            // fall back to the slug as title instead of dropping the entry.
            assertEquals(listOf("qihuan", "skip"), themes.map { it.id })
            assertEquals("奇幻", themes.first().title)
            assertEquals("skip", themes.last().title)
            assertEquals(42, themes.first().itemCount)
            assertEquals(1, themes.last().itemCount)
            assertTrue(requests.any { it.url.contains("/theme/book/count") && it.url.contains("limit=500") })
        } finally {
            RustContract.setLegacyForbidden(false)
        }
    }
}
