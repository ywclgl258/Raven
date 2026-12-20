package com.raven.app.feature.reader.novel

import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SiteId
import java.nio.file.Files
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelVolume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelReaderSupportTest {

    @Test
    fun `formatNovelParagraph normalizes leading whitespace and prepends fullwidth indent`() {
        assertEquals("\u3000\u3000正文第一段", formatNovelParagraph("  \u3000正文第一段  ", indentChars = 2))
        assertEquals("无缩进文本", formatNovelParagraph("\u3000\u3000无缩进文本", indentChars = 0))
        assertEquals("", formatNovelParagraph("  \u3000  ", indentChars = 2))
    }

    @Test
    fun `paginateNovelContent splits long paragraphs and isolates illustrations`() {
        val longText = "这是一段很长的轻小说测试正文，用来验证横向分页计算不会丢失任何文字内容，并且能够均匀切分到多个页面中。" +
            "第二句继续补充长度确保超过单页容量限制。"
        val blocks = listOf(
            NovelContentBlock.Paragraph(longText),
            NovelContentBlock.Image("https://img.example.com/illust.jpg"),
            NovelContentBlock.Paragraph("插图之后的段落。"),
        )
        val pages = paginateNovelContent(
            title = "第一章",
            blocks = blocks,
            charsPerLine = 16,
            linesPerPage = 5,
            indentChars = 2,
            paragraphGapLines = 0.5f,
        )
        assertTrue(pages.size >= 3)
        val reconstructedFirstBlock = pages.flatMap { it.items }
            .filter { it.blockIndex == 0 }
            .joinToString("") { it.textOverride.orEmpty() }
        assertEquals("\u3000\u3000$longText", reconstructedFirstBlock)
        val imagePage = pages.first { page -> page.items.any { it.block is NovelContentBlock.Image } }
        assertEquals(1, imagePage.items.size)
        assertEquals(0, findPageIndexForBlock(pages, 0))
        assertEquals(pages.indexOf(imagePage), findPageIndexForBlock(pages, 1))
    }

    @Test
    fun `NovelChapterCache writes reads clears chapters and persists progress`() {
        val root = Files.createTempDirectory("novel_cache_test").toFile()
        try {
            val cache = NovelChapterCache(root)
            val chapter = NovelChapterContent(
                siteId = SiteId.LINOVELIB,
                novelId = "1001",
                chapterId = "ch_1",
                title = "序章",
                url = "https://www.linovelib.com/novel/1001/1.html",
                blocks = listOf(NovelContentBlock.Paragraph("第一行正文")),
            )
            cache.writeChapter(chapter)
            val loaded = cache.readChapter(SiteId.LINOVELIB, "1001", "ch_1")
            assertNotNull(loaded)
            assertEquals("序章", loaded?.title)
            assertEquals(setOf("ch_1"), cache.cachedChapterIds(SiteId.LINOVELIB, "1001"))

            cache.saveChapterProgress(SiteId.LINOVELIB, "1001", "ch_1", percent = 68, blockIndex = 4)
            val progressMap = cache.readProgressMap(SiteId.LINOVELIB, "1001")
            assertEquals(68, progressMap["ch_1"]?.percent)
            assertEquals(4, progressMap["ch_1"]?.blockIndex)

            cache.clearNovelCache(SiteId.LINOVELIB, "1001")
            assertNull(cache.readChapter(SiteId.LINOVELIB, "1001", "ch_1"))
            assertEquals(68, cache.readProgressMap(SiteId.LINOVELIB, "1001")["ch_1"]?.percent)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `NovelTypographySettings sanitized clamps out of range fields`() {
        val clamped = NovelTypographySettings(
            fontSizeSp = 99,
            lineHeight = 0.2f,
            paragraphSpacingDp = 1,
            paragraphIndentChars = 10,
            horizontalMarginDp = 200,
            themeId = "  ",
            ttsSpeechRate = 9.0f,
        ).sanitized()
        assertEquals(NovelTypographySettings.MAX_FONT_SIZE_SP, clamped.fontSizeSp)
        assertEquals(NovelTypographySettings.MIN_LINE_HEIGHT, clamped.lineHeight)
        assertEquals(NovelTypographySettings.MIN_PARAGRAPH_SPACING_DP, clamped.paragraphSpacingDp)
        assertEquals(NovelTypographySettings.MAX_PARAGRAPH_INDENT_CHARS, clamped.paragraphIndentChars)
        assertEquals(NovelTypographySettings.MAX_HORIZONTAL_MARGIN_DP, clamped.horizontalMarginDp)
        assertEquals(NovelTypographySettings.DEFAULT_THEME_ID, clamped.themeId)
        assertEquals(NovelTypographySettings.MAX_TTS_SPEECH_RATE, clamped.ttsSpeechRate)
    }

    @Test
    fun `resolveNovelChapterIdFromUrl preserves copynovel volume entry ids`() {
        assertEquals("7-e0", resolveNovelChapterIdFromUrl("https://www.mangacopy.com/book/demo/volume/7-e0"))
        assertEquals("a1b2-c3d4-e12", resolveNovelChapterIdFromUrl("https://www.mangacopy.com/book/demo/volume/a1b2-c3d4-e12"))
    }

    @Test
    fun `NovelFontFamily resolves persisted ids with a sans fallback`() {
        assertEquals(NovelFontFamily.SERIF, NovelFontFamily.fromId("SERIF"))
        assertEquals(NovelFontFamily.MONO, NovelFontFamily.fromId(" mono "))
        assertEquals(NovelFontFamily.SYSTEM, NovelFontFamily.fromId("SYSTEM"))
        assertEquals(NovelFontFamily.SANS, NovelFontFamily.fromId(null))
        assertEquals(NovelFontFamily.SANS, NovelFontFamily.fromId("bogus"))
        assertEquals(com.raven.app.core.designsystem.theme.RavenFontFamily, NovelFontFamily.SANS.resolve())
        assertEquals(androidx.compose.ui.text.font.FontFamily.Serif, NovelFontFamily.SERIF.resolve())
        assertEquals(androidx.compose.ui.text.font.FontFamily.Monospace, NovelFontFamily.MONO.resolve())
        assertEquals(androidx.compose.ui.text.font.FontFamily.SansSerif, NovelFontFamily.SYSTEM.resolve())
    }

    @Test
    fun `NovelPageAnimation resolves persisted ids with a slide fallback`() {
        assertEquals(NovelPageAnimation.FADE, NovelPageAnimation.fromId("FADE"))
        assertEquals(NovelPageAnimation.NONE, NovelPageAnimation.fromId("none"))
        assertEquals(NovelPageAnimation.SLIDE, NovelPageAnimation.fromId(null))
        assertEquals(NovelPageAnimation.SLIDE, NovelPageAnimation.fromId(""))
    }

    @Test
    fun `novel toc target index and clock alignment resolve accurately`() {
        val v1 = NovelVolume(
            id = "v1",
            title = "V1",
            chapters = listOf(
                NovelChapterRef(id = "c1", title = "C1", url = "u1"),
                NovelChapterRef(id = "c2", title = "C2", url = "u2"),
            ),
        )
        val v2 = NovelVolume(
            id = "v2",
            title = "V2",
            chapters = listOf(
                NovelChapterRef(id = "c3", title = "C3", url = "u3"),
            ),
        )
        val ordered = listOf(0 to v1, 1 to v2)
        // v1 expanded: header(0), c1(1), c2(2), v2 header(3), c3(4)
        assertEquals(2, resolveNovelTocTargetIndex(ordered, setOf(0, 1), emptySet(), emptyMap(), "c2", isReversed = false))
        assertEquals(4, resolveNovelTocTargetIndex(ordered, setOf(0, 1), emptySet(), emptyMap(), "c3", isReversed = false))
        // When v1 collapsed, falls back to v1 header(0) and v2 header becomes index 1 -> c3 at 2
        assertEquals(2, resolveNovelTocTargetIndex(ordered, setOf(1), emptySet(), emptyMap(), "c3", isReversed = false))

        assertEquals(60_000L, resolveNovelClockMinuteDelayMs(0L))
        assertEquals(15_000L, resolveNovelClockMinuteDelayMs(45_000L))
        assertEquals(250L, resolveNovelClockMinuteDelayMs(59_900L))
    }
}
