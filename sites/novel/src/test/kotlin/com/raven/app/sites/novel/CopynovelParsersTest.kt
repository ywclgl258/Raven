package com.raven.app.sites.novel

import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JSON-contract tests for CopyManga light-novel parsing. Fixtures mirror the official
 * `/api/v3` payloads; no sockets, disk, clock or Android APIs are touched.
 */
class CopynovelParsersTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun obj(raw: String): JsonObject = json.parseToJsonElement(raw).jsonObject

    private val bookJson = """
        {
          "path_word":"overlord","name":" 不死者之王 ",
          "cover":"https://hi77-overseas.mangafunb.fun/cover.jpg.328x422.jpg",
          "brief":"简介内容","popular":9500,"datetime_updated":"2026-11-01",
          "author":[{"name":"丸山","path_word":"maruyama"},{"name":"丸山","path_word":"maruyama"}],
          "theme":[{"name":"奇幻","path_word":"qihuan"}],
          "parodies":[{"name":"作品A","path_word":"p1"}],
          "status":{"value":0,"display":"连载中"},"region":{"value":0,"display":"日本"}
        }
    """.trimIndent()

    @Test
    fun `parseBookSummary cleans text strips cover sizing and de-duplicates authors and tags`() {
        val item = CopynovelParsers.parseBookSummary(obj(bookJson))!!

        assertEquals(SiteId.COPYNOVEL, item.siteId)
        assertEquals("overlord", item.id)
        assertEquals("不死者之王", item.title)
        assertEquals("https://www.mangacopy.com/book/overlord", item.url)
        assertEquals("https://hi77-overseas.mangafunb.fun/cover.jpg", item.coverUrl)
        assertEquals(9500L, item.views)
        assertEquals("2026-11-01", item.dateLabel)
        assertEquals("丸山", item.author?.name)
        assertEquals(listOf("奇幻"), item.tags.map { it.label })
        assertEquals("简介内容", item.extra["summary"])
    }

    @Test
    fun `parseBookSummary accepts a nested book wrapper and rejects missing identity or blank name`() {
        assertEquals("overlord", CopynovelParsers.parseBookSummary(obj("""{"book":$bookJson}"""))!!.id)
        assertNull(CopynovelParsers.parseBookSummary(obj("""{"name":"缺 id"}""")))
        assertNull(CopynovelParsers.parseBookSummary(obj("""{"path_word":"x","name":"   "}""")))
    }

    @Test
    fun `parseNovelDetail keeps lazy volumes lazy and eagerly builds volumes that ship contents`() {
        val detailResults = obj("""{"book":$bookJson}""")
        val volumes = obj(
            """
            {"list":[
              {"id":"7","name":"第七卷","contents":[]},
              {"id":"8","name":"第八卷","contents":[
                {"name":"序章","content_type":1,"start_lines":0,"end_lines":1}
              ]},
              {"name":"缺少 id","contents":[]}
            ]}
            """.trimIndent(),
        )

        val detail = CopynovelParsers.parseNovelDetail("overlord", detailResults, volumes)

        assertEquals("不死者之王", detail.item.title)
        assertEquals("连载中", detail.statusLabel)
        assertEquals("日本", detail.imprint)
        assertEquals("简介内容", detail.description)
        assertEquals(listOf("奇幻", "作品A"), detail.tags.map { it.label })
        assertEquals(2, detail.volumes.size)

        val lazy = detail.volumes[0]
        assertEquals("7", lazy.id)
        assertTrue(lazy.lazyChapters)
        assertTrue(lazy.chapters.isEmpty())
        assertEquals("https://www.mangacopy.com/book/overlord/volume/7", lazy.detailUrl)

        val eager = detail.volumes[1]
        assertFalse(eager.lazyChapters)
        assertEquals(1, eager.chapters.size)
        assertEquals("8-e0", eager.chapters.single().id)
        assertEquals(1, detail.item.pageCount)
    }

    @Test
    fun `parseNovelDetail tolerates missing book fields with stable defaults`() {
        val detail = CopynovelParsers.parseNovelDetail(
            "fallback",
            obj("""{"book":{"path_word":"fallback"}}"""),
            obj("""{"list":[]}"""),
        )

        assertEquals("轻小说 fallback", detail.item.title)
        assertEquals("", detail.description)
        assertNull(detail.item.pageCount)
        assertTrue(detail.volumes.isEmpty())
    }

    @Test
    fun `parseVolumeDetail maps flags and rejects missing volume or id`() {
        val volume = obj(
            """
            {
              "is_lock":false,"is_login":true,"is_vip":false,"is_mobile_bind":true,
              "book":{"path_word":"overlord","name":"不死者之王"},
              "volume":{
                "id":"7","name":"第七卷","prev":"6","next":"8",
                "txt_addr":"https://cdn.example.invalid/vol7.txt","txt_encoding":"GBK","contents":[]
              }
            }
            """.trimIndent(),
        )

        val detail = CopynovelParsers.parseVolumeDetail("fallback", volume)
        assertEquals("overlord", detail.bookPathWord)
        assertEquals("不死者之王", detail.bookName)
        assertEquals("7", detail.volume.id)
        assertEquals("6", detail.volume.prevId)
        assertEquals("8", detail.volume.nextId)
        assertEquals("https://cdn.example.invalid/vol7.txt", detail.txtAddr)
        assertEquals("GBK", detail.txtEncoding)
        assertFalse(detail.isLocked)
        assertTrue(detail.isLoggedIn)
        assertTrue(detail.isMobileBound)
        assertFalse(detail.isVip)

        val fallback = CopynovelParsers.parseVolumeDetail(
            "fallback",
            obj("""{"volume":{"id":"9","name":"第九卷"}}"""),
        )
        assertEquals("fallback", fallback.bookPathWord)
        assertEquals("", fallback.txtAddr)

        val missingVolume = assertThrows(SiteException.ParseError::class.java) {
            CopynovelParsers.parseVolumeDetail("overlord", obj("""{"book":{}}"""))
        }
        assertTrue(missingVolume.message.orEmpty().contains("分卷数据为空"))

        val missingId = assertThrows(SiteException.ParseError::class.java) {
            CopynovelParsers.parseVolumeDetail("overlord", obj("""{"volume":{"name":"无 id"}}"""))
        }
        assertTrue(missingId.message.orEmpty().contains("分卷编号缺失"))
    }

    private val groupedVolume = obj(
        """
        {
          "is_lock":false,"is_login":true,
          "book":{"path_word":"overlord"},
          "volume":{
            "id":"7","name":"第七卷","prev":"6","next":"8",
            "txt_addr":"https://cdn.example.invalid/vol7.txt","txt_encoding":"UTF-8",
            "contents":[
              {"name":"第一章","content_type":1,"start_lines":0,"end_lines":2},
              {"name":"插图","content_type":2,"content":"https://cdn.example.invalid/a.jpg"},
              {"name":"插图","content_type":2,"content":"https://cdn.example.invalid/b.jpg"},
              {"name":"第二章","content_type":1,"start_lines":2,"end_lines":4}
            ]
          }
        }
        """.trimIndent(),
    )

    @Test
    fun `buildChapterContent slices exact line ranges and wires cross-chapter navigation`() = runTest {
        val detail = CopynovelParsers.parseVolumeDetail("overlord", groupedVolume)
        val text = { "l0\nl1\nl2\nl3" }

        val first = CopynovelParsers.buildChapterContent("overlord", detail, null, openLast = false, text)
        assertEquals("7-e0", first.chapterId)
        assertEquals("第一章", first.title)
        assertEquals(listOf(NovelContentBlock.Paragraph("l0"), NovelContentBlock.Paragraph("l1")), first.blocks)
        assertEquals("https://www.mangacopy.com/book/overlord/volume/6-last", first.prevChapterUrl)
        assertEquals("https://www.mangacopy.com/book/overlord/volume/7-e1", first.nextChapterUrl)

        val last = CopynovelParsers.buildChapterContent("overlord", detail, targetEntryIndex = null, openLast = true, text)
        assertEquals("7-e3", last.chapterId)
        assertEquals(listOf(NovelContentBlock.Paragraph("l2"), NovelContentBlock.Paragraph("l3")), last.blocks)
        assertEquals("https://www.mangacopy.com/book/overlord/volume/7-e1", last.prevChapterUrl)
        assertEquals("https://www.mangacopy.com/book/overlord/volume/8", last.nextChapterUrl)
    }

    @Test
    fun `buildChapterContent resolves an image entry by row index without decoding text`() = runTest {
        val detail = CopynovelParsers.parseVolumeDetail("overlord", groupedVolume)
        var textRequested = false

        val image = CopynovelParsers.buildChapterContent(
            "overlord",
            detail,
            targetEntryIndex = 1,
            openLast = false,
            decodedTextProvider = { textRequested = true; error("must not decode text for image groups") },
        )

        assertFalse(textRequested)
        assertEquals("7-e1", image.chapterId)
        assertEquals("插图 (2P)", image.title)
        assertEquals(
            listOf(
                NovelContentBlock.Image(url = "https://cdn.example.invalid/a.jpg", referer = "https://www.mangacopy.com/"),
                NovelContentBlock.Image(url = "https://cdn.example.invalid/b.jpg", referer = "https://www.mangacopy.com/"),
            ),
            image.blocks,
        )
        assertEquals("https://www.mangacopy.com/book/overlord/volume/7-e0", image.prevChapterUrl)
        assertEquals("https://www.mangacopy.com/book/overlord/volume/7-e3", image.nextChapterUrl)
    }

    @Test
    fun `buildChapterContent rejects out-of-range line indices and empty volumes`() = runTest {
        val badRange = obj(
            """
            {"volume":{"id":"7","name":"第七卷","contents":[
              {"name":"坏章节","content_type":1,"start_lines":0,"end_lines":99}
            ]}}
            """.trimIndent(),
        )
        val detail = CopynovelParsers.parseVolumeDetail("overlord", badRange)
        val error = assertThrows(SiteException.ParseError::class.java) {
            kotlinx.coroutines.runBlocking {
                CopynovelParsers.buildChapterContent("overlord", detail, null, false) { "only-one-line" }
            }
        }
        assertTrue(error.message.orEmpty().contains("行号超出范围"))

        val empty = CopynovelParsers.parseVolumeDetail(
            "overlord",
            obj("""{"volume":{"id":"9","name":"空卷","contents":[]}}"""),
        )
        val emptyError = assertThrows(SiteException.ParseError::class.java) {
            kotlinx.coroutines.runBlocking {
                CopynovelParsers.buildChapterContent("overlord", empty, null, false) { "text" }
            }
        }
        assertTrue(emptyError.message.orEmpty().contains("暂无可阅读章节"))
    }

    @Test
    fun `buildChapterContent falls back to an enclosing group when the saved entry index disappeared`() = runTest {
        val shrunk = obj(
            """
            {"volume":{"id":"1","name":"第一卷","contents":[
              {"name":"第一章","content_type":1,"start_lines":0,"end_lines":1},
              {"name":"第二章","content_type":1,"start_lines":1,"end_lines":2}
            ]}}
            """.trimIndent(),
        )
        val detail = CopynovelParsers.parseVolumeDetail("overlord", shrunk)

        val content = CopynovelParsers.buildChapterContent("overlord", detail, targetEntryIndex = 2, openLast = false) {
            "l0\nl1"
        }

        assertEquals("1-e1", content.chapterId)
        assertEquals("第二章", content.title)
    }

    @Test
    fun `buildChapterContent drops blank lines and decodes character references in paragraphs`() = runTest {
        val detail = CopynovelParsers.parseVolumeDetail(
            "overlord",
            obj(
                """
                {"volume":{"id":"1","name":"第一卷","contents":[
                  {"name":"第一章","content_type":1,"start_lines":0,"end_lines":4}
                ]}}
                """.trimIndent(),
            ),
        )

        val chapter = CopynovelParsers.buildChapterContent("overlord", detail, null, false) {
            "&#65;第一行\n\n  \n&#x42;第二行"
        }

        assertEquals(
            listOf(NovelContentBlock.Paragraph("A第一行"), NovelContentBlock.Paragraph("B第二行")),
            chapter.blocks,
        )
    }
}
