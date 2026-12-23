package com.raven.app.sites.comic

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `raw_response_to_complete_result` for HotManga (`relamanhua`) under armed native mode.
 */
class RelamanhuaRawResponseToCompleteResultTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val descriptor = RelamanhuaSitePlugin.DESCRIPTOR

    private fun armed(block: () -> Unit) {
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
    fun homeAndFeedRawJsonDecodeThroughNativeParsers() {
        val homeBody = """
            {"code":200,"results":{
                "banners":[{"comic":{"name":"热漫封面","path_word":"hot-b1","is_lock":1}}],
                "recs":{"list":[{"name":"热漫推荐","path_word":"hot-r1","popular":420}]},
                "rankDayComics":{"list":[{"sort":1,"sort_last":5,"comic":{"name":"日榜一","path_word":"hot-k1"}}]},
                "newComics":[{"name":"连载一","path_word":"hot-n1"}],
                "finishComics":{"list":[{"name":"完结一","path_word":"hot-f1"}]}
            }}
        """.trimIndent()
        val feedBody = """
            {"code":200,"results":{"list":[
                {"name":"热漫甲","path_word":"rm-1","popular":100,"is_lock":1,
                 "author":[{"name":"作者甲"}],"theme":[{"path_word":"rexue","name":"热血"}]},
                {"name":"热漫乙","path_word":"rm-2","popular":250}
            ],"offset":0,"total":50}}
        """.trimIndent()

        armed {
            val home = CopyHotParsers.nativeHome(homeBody, descriptor)
            assertTrue("native home must parse raw relamanhua payload", home != null)
            assertEquals(listOf("hot-b1"), home!!.banners.map { it.id })
            assertEquals("阅读受限", home.banners.single().extra["accessLabel"])
            assertEquals(listOf("hot-r1"), home.recs.map { it.id })
            assertEquals(listOf("hot-k1"), home.rankDay.map { it.id })
            assertTrue(home.newest.isEmpty())
            assertEquals(listOf("hot-f1"), home.finished.map { it.id })

            val feed = CopyHotParsers.nativeFeed(feedBody, "https://www.relamanhua.com", SiteId.RELAMANHUA)
            assertTrue("native feed must parse raw relamanhua payload", feed != null)
            assertEquals(listOf("rm-1", "rm-2"), feed!!.items.map { it.id })
            assertEquals("阅读受限", feed.items.first().extra["accessLabel"])
            assertEquals(50, feed.total)
        }
    }

    @Test
    fun chapterPageAndDetailMetadataDecodeThroughNativeParsers() {
        val rows = json.parseToJsonElement(
            """[{"uuid":"c1","name":"第1话","datetime_created":"2026-12-01","is_lock":0},
                {"uuid":"c2","name":"第2话","datetime_created":"2026-12-02","is_lock":1}]""",
        ).jsonArray
        val comic = json.parseToJsonElement(
            """{"name":"热漫详情","alias":"Alias","brief":"简介文本",
                "author":[{"name":"作者A","path_word":"a1"}],
                "theme":[{"name":"冒险","path_word":"maoxian"}],
                "status":{"display":"连载中"}}""",
        ).jsonObject

        armed {
            val page = nativeChapterPage(rows, "default", "默认", offset = 0, previousTotal = null, total = 2)
            assertTrue("native chapter page must decode raw json", page != null)
            assertEquals(listOf("c1", "c2"), page!!.entries.map { it.uuid })
            assertEquals(false, page.entries[0].locked)
            assertEquals(true, page.entries[1].locked)
            assertEquals(true, page.complete)

            val meta = CopyHotParsers.nativeMetadata(comic)
            assertTrue("native metadata must decode raw comic object", meta != null)
            assertEquals("作者A", meta!!.authors.single().name)
            assertEquals("maoxian", meta.tags.single().slug)
        }
    }

    @Test
    fun malformedAndChallengeResponsesRefuseKotlinFallbackWhenArmed() {
        armed {
            assertThrows(IllegalStateException::class.java) {
                CopyHotParsers.nativeHome("<html>challenge</html>", descriptor)
            }
            assertThrows(IllegalStateException::class.java) {
                CopyHotParsers.nativeFeed("""{"code":200,"results":{}}""", "https://www.relamanhua.com", SiteId.RELAMANHUA)
            }
            assertThrows(SiteException.Forbidden::class.java) {
                CopyHotParsers.nativeHome("""{"code":210,"message":"verify"}""", descriptor)
            }
        }
    }
}
