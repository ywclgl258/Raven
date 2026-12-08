package com.raven.app.feature.reader.novel

import androidx.compose.ui.graphics.Color
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelAnnotationSupportTest {

    private val raw = "  正文第一段，含标点。"

    private fun annotation(start: Int, end: Int, color: String = "AMBER") = NovelAnnotation(
        id = 1L, siteId = SiteId.LINOVELIB, mediaId = "1", chapterId = "c1",
        blockIndex = 0, startOffset = start, endOffset = end, color = color,
    )

    @Test
    fun `buildNovelFormattedParagraph strips leading whitespace and records indent`() {
        val paragraph = buildNovelFormattedParagraph(raw, indentChars = 2)
        assertEquals("　　正文第一段，含标点。", paragraph.text)
        assertEquals(2, paragraph.prefixStart)
        assertEquals(2, paragraph.indentLength)
        assertEquals(10, paragraph.contentLength)
    }

    @Test
    fun `raw and formatted offsets round-trip through the indent`() {
        val paragraph = buildNovelFormattedParagraph(raw, indentChars = 2)
        assertEquals(2, rawOffsetToFormatted(paragraph, paragraph.prefixStart))
        assertEquals(paragraph.prefixStart, formattedOffsetToRaw(paragraph, 2))
        assertEquals(paragraph.prefixStart + 3, formattedOffsetToRaw(paragraph, 5))
        // Clamps outside the trimmed span.
        assertEquals(paragraph.prefixStart, formattedOffsetToRaw(paragraph, 0))
        assertEquals(paragraph.prefixStart + 10, formattedOffsetToRaw(paragraph, 999))
    }

    @Test
    fun `highlight spans are shifted onto the formatted paragraph`() {
        val paragraph = buildNovelFormattedParagraph(raw, indentChars = 2)
        val rendered = buildNovelParagraph(
            paragraph = paragraph,
            annotations = listOf(annotation(paragraph.prefixStart, paragraph.prefixStart + 2)),
            highlightColor = { Color.Red },
            selection = null,
            selectionColor = Color.Blue,
        )
        assertEquals(paragraph.text, rendered.text)
        assertEquals(1, rendered.spanStyles.size)
        assertEquals(2, rendered.spanStyles[0].start)
        assertEquals(4, rendered.spanStyles[0].end)
    }

    @Test
    fun `bookmark mark shifts highlights and is not treated as a span`() {
        val paragraph = buildNovelFormattedParagraph(raw, indentChars = 2)
        val bookmark = annotation(NovelAnnotation.NO_SPAN, NovelAnnotation.NO_SPAN)
        val rendered = buildNovelParagraph(
            paragraph = paragraph,
            annotations = listOf(bookmark, annotation(paragraph.prefixStart, paragraph.prefixStart + 2)),
            highlightColor = { Color.Red },
            selection = null,
            selectionColor = Color.Blue,
        )
        assertTrue(rendered.text.startsWith(NOVEL_BOOKMARK_MARK))
        assertEquals(NOVEL_BOOKMARK_MARK.length + 2, rendered.spanStyles.single().start)
    }

    @Test
    fun `selection from a zero-width long press falls back to the whole paragraph`() {
        val paragraph = buildNovelFormattedParagraph(raw, indentChars = 2)
        val selection = novelSelectionFromRendered(
            raw = raw, paragraph = paragraph, blockIndex = 0,
            renderedStart = 4, renderedEnd = 4, bookmarkMarkLength = 0,
        )
        assertEquals(paragraph.prefixStart, selection.startOffset)
        assertEquals(paragraph.prefixStart + paragraph.contentLength, selection.endOffset)
        assertNotNull(selection.excerpt)
    }

    @Test
    fun `slice paragraph clips spans crossing the slice boundary`() {
        val paragraph = buildNovelFormattedParagraph(raw, indentChars = 0)
        val slice = paragraph.text.substring(2, 6)
        val rendered = buildNovelSliceParagraph(
            sliceText = slice, sliceOffset = 2, paragraph = paragraph,
            annotations = listOf(annotation(paragraph.prefixStart, paragraph.prefixStart + 6)),
            highlightColor = { Color.Red },
            selection = null,
            selectionColor = Color.Blue,
        )
        assertEquals(slice, rendered.text)
        assertEquals(0, rendered.spanStyles.single().start)
        assertEquals(slice.length, rendered.spanStyles.single().end)
    }

    @Test
    fun `excerpt adds a leading ellipsis when the span starts mid-paragraph`() {
        assertEquals("…第一段，含", novelExcerpt(raw, 4, 9, 20))
        assertEquals("正文", novelExcerpt(raw, 0, 4, 20))
        assertTrue(novelExcerpt(raw, 0, 9, 3).length <= 4)
    }

    @Test
    fun `annotation summary prefers note over excerpt and labels bookmarks`() {
        val note = annotation(1, 3).copy(note = "想法", textExcerpt = "摘录")
        assertEquals("想法", note.summaryLine())
        val bookmark = annotation(NovelAnnotation.NO_SPAN, NovelAnnotation.NO_SPAN)
        assertEquals("书签", bookmark.summaryLine())
        assertEquals("书签", bookmark.entryTitle)
        assertTrue(note.isNote())
        assertTrue(!bookmark.isNote())
    }
}
