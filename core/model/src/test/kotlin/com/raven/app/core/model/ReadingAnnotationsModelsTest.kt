package com.raven.app.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingAnnotationsModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `novel annotation defaults to an unassigned row without a span`() {
        val annotation = NovelAnnotation(
            siteId = SiteId.MANGACOPY,
            mediaId = "novel-1",
            chapterId = "chapter-1",
        )

        assertEquals(NovelAnnotation.ID_UNASSIGNED, annotation.id)
        assertEquals(NovelAnnotation.NO_SPAN, annotation.startOffset)
        assertEquals(NovelAnnotation.NO_SPAN, annotation.endOffset)
        assertEquals(0, annotation.blockIndex)
        assertTrue(annotation.note == null && annotation.color == null)
    }

    @Test
    fun `novel annotation round-trips through json with a highlighted span`() {
        val annotation = NovelAnnotation(
            id = 7L,
            siteId = SiteId.MANGACOPY,
            mediaId = "novel-1",
            chapterId = "chapter-1",
            chapterTitle = "序章",
            chapterIndex = 1,
            blockIndex = 3,
            startOffset = 10,
            endOffset = 24,
            textExcerpt = "测试划线文本",
            note = "重点",
            color = "YELLOW",
            createdAt = 1_000L,
            updatedAt = 2_000L,
        )

        val decoded = json.decodeFromString<NovelAnnotation>(json.encodeToString(annotation))

        assertEquals(annotation, decoded)
        assertEquals(10, decoded.startOffset)
        assertEquals(24, decoded.endOffset)
    }

    @Test
    fun `reading session keeps kind and page count`() {
        val session = ReadingSession(
            siteId = SiteId.MANGACOPY,
            mediaId = "comic-1",
            mediaKind = ReadingSessionKind.SERIAL_COMIC,
            mediaTitle = "连载",
            startedAt = 5_000L,
            durationMs = 60_000L,
            pagesRead = 12,
        )

        val decoded = json.decodeFromString<ReadingSession>(json.encodeToString(session))

        assertEquals(session, decoded)
        assertEquals("SERIAL_COMIC", decoded.mediaKind)
        assertEquals(12, decoded.pagesRead)
    }

    @Test
    fun `reading time stat aggregates a single book`() {
        val stat = ReadingTimeStat(
            siteId = SiteId.MANGACOPY,
            mediaId = "novel-2",
            mediaTitle = "长篇",
            totalDurationMs = 3_600_000L,
        )

        val decoded = json.decodeFromString<ReadingTimeStat>(json.encodeToString(stat))

        assertEquals(stat, decoded)
        assertEquals(3_600_000L, decoded.totalDurationMs)
    }
}
