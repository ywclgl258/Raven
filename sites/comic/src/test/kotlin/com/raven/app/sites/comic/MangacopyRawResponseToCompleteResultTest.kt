package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.safeObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for the CopyManga (`mangacopy`) and HotManga
 * (`relamanhua`) app pipeline.
 *
 * Each test feeds an unmodified upstream JSON response into the native parsers and compares
 * the complete result with the Kotlin contract. The forbid-legacy mode is armed for the
 * whole test body: an operation the native core cannot answer throws at once instead of
 * silently falling back to the Kotlin extractor.
 */
class MangacopyRawResponseToCompleteResultTest {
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

    @Test
    fun homeIndexResponseFillsAllFiveShelvesThroughTheNativeHome() {
        val body = """
            {"code":200,"results":{
                "banners":[{"type":1,"comic":{"name":"横幅","path_word":"banner-book",
                    "cover":"https://img.example.invalid/b.jpg.328x422.jpg",
                    "author":[{"name":"作者甲","path_word":"a1"}],"theme":[{"name":"奇幻","path_word":"qihuan"}]}},
                    {"type":2,"comic":{"name":"广告位","path_word":"ad-book"}}],
                "recComics":{"list":[{"comic":{"name":"推荐一","path_word":"rec-1","popular":1200,
                    "datetime_updated":"2026-12-01"}},
                    {"name":"无效行"}]},
                "rankDayComics":{"list":[{"sort":3,"sort_last":9,"comic":{"name":"日榜","path_word":"rank-1"}}]},
                "newComics":[{"name":"新作甲","path_word":"new-1"},{"name":"新作乙","path_word":"new-2"}],
                "finishComics":{"list":[{"name":"完结甲","path_word":"done-1"}]}
            }}
        """.trimIndent()
        val descriptor = MangacopySitePlugin.DESCRIPTOR
        val expected = obj(body).safeObject("results")!!.homeRows(descriptor)
        withLegacyForbidden {
            val native = CopyHotParsers.nativeHome(body, descriptor)
            assertTrue("native home must decode the raw response", native != null)
            assertEquals(expected, native)
            assertEquals(listOf("banner-book"), native!!.banners.map { it.id })
            assertEquals(listOf("rec-1"), native.recs.map { it.id })
            assertEquals("↑ 6 位", native.rankDay.single().extra["badge"])
            assertEquals("上升", native.rankDay.single().extra["filter.榜单变化"])
            assertEquals(listOf("new-1", "new-2"), native.newest.map { it.id })
            assertEquals(listOf("done-1"), native.finished.map { it.id })
            assertEquals(2, native.newestCount)
            assertEquals("https://www.mangacopy.com/comic/rec-1", native.recs.single().url)
            assertEquals(1200L, native.recs.single().views)
        }
    }

    @Test
    fun hotMangaHomeKeepsItsOwnShelfContractAndLockFlag() {
        val body = """
            {"code":200,"results":{
                "banners":[{"comic":{"name":"热漫横幅","path_word":"hot-banner","is_lock":1}}],
                "recs":{"list":[{"name":"热漫推荐","path_word":"hot-rec"}]},
                "rankDayComics":{"list":[{"name":"热漫榜","path_word":"hot-rank"}]},
                "newComics":null,
                "finishComics":{"list":[{"name":"热漫完结","path_word":"hot-done"}]}
            }}
        """.trimIndent()
        val descriptor = RelamanhuaSitePlugin.DESCRIPTOR
        val expected = obj(body).safeObject("results")!!.homeRows(descriptor)
        withLegacyForbidden {
            val native = CopyHotParsers.nativeHome(body, descriptor)
            assertEquals(expected, native)
            assertTrue(native!!.banners.single().extra["accessLabel"] == "阅读受限")
            assertTrue(native.newest.isEmpty())
            assertEquals(0, native.newestCount)
            assertEquals(listOf("hot-rec"), native.recs.map { it.id })
            assertEquals(listOf("hot-rank"), native.rankDay.map { it.id })
            assertEquals(listOf("hot-done"), native.finished.map { it.id })
        }
    }

    @Test
    fun newestListResponseFeedsTheNativeFeedWithCursorsAndTotals() {
        val body = """
            {"code":200,"results":{"list":[
                {"name":"连载甲","path_word":"serial-1","popular":0,
                 "author":[{"name":"作者乙"}],"theme":[{"path_word":"xuanyi","name":"悬疑"}]},
                {"name":"连载乙","path_word":"serial-2","popular":"3000000000",
                 "datetime_updated":"2026-12-05","author":[{},{"name":"作者丙","path_word":"a3"}]}],
                "offset":21,"total":63}}
        """.trimIndent()
        val base = "https://www.mangacopy.com"
        withLegacyForbidden {
            val native = CopyHotParsers.nativeFeed(body, base, SiteId.MANGACOPY)
            assertTrue("native feed must decode the raw response", native != null)
            val expected = obj(body).safeObject("results")!!.feedRows(MangacopySitePlugin.DESCRIPTOR)
            assertEquals(expected, native)
            assertEquals(2, native!!.rowCount)
            assertEquals(63, native.total)
            assertEquals(21, native.offset)
            assertEquals("serial-1", native.items.first().id)
            assertNull(native.items.first().views)
            assertEquals(3000000000L, native.items.last().views)
            assertEquals("作者丙", native.items.last().author?.name)
            assertEquals("https://www.mangacopy.com/comic/serial-2", native.items.last().url)
        }
    }

    @Test
    fun searchFeedWithoutCursorFieldsStaysNullableInBothEngines() {
        val body = """{"code":200,"results":{"list":[{"name":"命中甲","path_word":"hit-1"}]}}"""
        val base = "https://www.mangacopy.com"
        withLegacyForbidden {
            val native = CopyHotParsers.nativeFeed(body, base, SiteId.MANGACOPY)
            val expected = obj(body).safeObject("results")!!.feedRows(MangacopySitePlugin.DESCRIPTOR)
            assertEquals(expected, native)
            assertNull(native!!.total)
            assertNull(native.offset)
            assertEquals(1, native.rowCount)
        }
    }

    @Test
    fun chapterListPageDeduplicatesAndOffsetsLikeTheKotlinDecoder() {
        val rowsArray = json.parseToJsonElement(
            """[{"uuid":"ch-1","name":"第一话","datetime_created":"2026-11-30"},
                {"uuid":"ch-1","name":"重复行"},
                {"uuid":"ch-2","name":"","is_lock":true}]""",
        ).jsonArray
        withLegacyForbidden {
            val native = nativeChapterPage(rowsArray, "main", "主要分组", offset = 7, previousTotal = null, total = 20)
            assertTrue("native chapter page must decode", native != null)
            assertEquals(10, native!!.nextOffset)
            assertEquals(20, native.total)
            assertEquals(false, native.complete)
            assertEquals(listOf("ch-1", "ch-2"), native.entries.map { it.uuid })
            assertEquals("第一话", native.entries.first().name)
            assertEquals("ch-2", native.entries.last().name)
            assertTrue(native.entries.last().locked)
            assertEquals("主要分组", native.entries.first().groupName)
            assertEquals("main", native.entries.first().groupPathWord)
        }
    }

    @Test
    fun chapterImageOrderRestoresTheWordsPermutationNatively() {
        val chapter = """
            {"contents":[{"url":"https://img.example.invalid/3.webp"},
                {"url":"https://img.example.invalid/1.webp"},
                {"url":"https://img.example.invalid/2.webp"}],
                "words":[2,0,1]}
        """.trimIndent()
        withLegacyForbidden {
            val ordered = CopyHotParsers.orderChapterImages(obj(chapter))
            assertEquals(
                listOf(
                    "https://img.example.invalid/1.webp",
                    "https://img.example.invalid/2.webp",
                    "https://img.example.invalid/3.webp",
                ),
                ordered,
            )
        }
    }

    @Test
    fun detailMetadataComposesDescriptionAndCategoriesFromTheRawObject() {
        val comic = """
            {"name":"样本作品","path_word":"sample","brief":"简介  文本","alias":"别称",
             "region":{"display":"地区"},"status":{"display":"完结"},"restrict":{"display":"限制"},
             "author":[{"name":"作者甲","path_word":"a1"}],
             "theme":[{"name":"奇幻","path_word":"qihuan"}],
             "females":[{"name":"后到","path_word":"qihuan"}],
             "popular":7000000000,"datetime_updated":"2026-12-08","uuid":"u-1",
             "last_chapter":{"name":"最终话"}}
        """.trimIndent()
        withLegacyForbidden {
            val native = requireNotNull(CopyHotParsers.nativeMetadata(obj(comic)))
            assertEquals(CopyHotParsers.parseComicMetadata(obj(comic)), native)
            assertEquals("地区 · 完结 · 限制\n别名：别称\n\n简介 文本", native.description)
            assertEquals(listOf("地区", "完结"), native.categories.map { it.label })
            assertEquals(listOf("qihuan"), native.tags.map { it.slug })
            assertEquals(7000000000L, native.popular)
            assertEquals("最终话", native.lastChapterName)
            assertEquals("u-1", native.comicUuid)
        }
    }

    @Test
    fun httpErrorEnvelopesSurfaceTypedFailuresThroughTheNativeFrame() {
        val forbidden = """{"code":403,"message":"无权访问","results":{"list":[]}}"""
        val challenge = """{"code":210,"message":"风控","results":{"list":[]}}"""
        val base = "https://www.mangacopy.com"
        withLegacyForbidden {
            val denied = assertThrows(SiteException.Forbidden::class.java) {
                CopyHotParsers.nativeFeed(forbidden, base, SiteId.MANGACOPY)
            }
            assertTrue(!denied.isChallenge)
            val blocked = assertThrows(SiteException.Forbidden::class.java) {
                CopyHotParsers.nativeFeed(challenge, base, SiteId.MANGACOPY)
            }
            assertTrue(blocked.isChallenge)
        }
    }

    @Test
    fun malformedAndUnknownBodiesYieldNullInsteadOfAnEmptyList() {
        val base = "https://www.mangacopy.com"
        // Anything outside the expected list shape yields "no native result", never a
        // fabricated empty catalog page.
        listOf(
            "<html>challenge</html>",
            """{"code":200,"results":{}}""",
            """{"code":200}""",
            """{"code":"200","results":{"list":"not-an-array"}}""",
        ).forEach { body -> assertNull(CopyHotParsers.nativeFeed(body, base, SiteId.MANGACOPY)) }

        assertNull(CopyHotParsers.nativeHome("<html>challenge</html>", MangacopySitePlugin.DESCRIPTOR))
        assertNull(CopyHotParsers.nativeHome("""{"code":200}""", MangacopySitePlugin.DESCRIPTOR))

        // A results object without shelves is an empty home in both engines, not an error.
        for (empty in listOf("""{"code":200,"results":{}}""", """{"code":"200","results":{"list":"not-an-array"}}""")) {
            val native = CopyHotParsers.nativeHome(empty, MangacopySitePlugin.DESCRIPTOR)
            if (RustParsers.available) {
                assertEquals(obj(empty).safeObject("results")!!.homeRows(MangacopySitePlugin.DESCRIPTOR), native)
            } else {
                assertNull(native)
            }
        }
    }

    @Test
    fun realEmptyPageSurvivesBothEnginesWithZeroRows() {
        val body = """{"code":200,"results":{"list":[]}}"""
        val base = "https://www.mangacopy.com"
        withLegacyForbidden {
            val native = CopyHotParsers.nativeFeed(body, base, SiteId.MANGACOPY)
            val expected = obj(body).safeObject("results")!!.feedRows(MangacopySitePlugin.DESCRIPTOR)
            assertEquals(expected, native)
            assertEquals(0, native!!.rowCount)
            assertTrue(native.items.isEmpty())
        }
    }
}
