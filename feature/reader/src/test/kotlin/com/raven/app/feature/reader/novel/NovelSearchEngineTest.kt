package com.raven.app.feature.reader.novel

import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelSearchEngineTest {
    private fun chapter(id: String, vararg paragraphs: String) = NovelChapterContent(
        siteId = SiteId.of("copynovel"),
        novelId = "n1",
        chapterId = id,
        title = "第 $id 章",
        url = "https://n.example/$id",
        blocks = paragraphs.map { NovelContentBlock.Paragraph(it) },
    )

    @Test fun findsCaseInsensitiveHitsWithOffsets() {
        val hits = NovelSearchEngine.search(
            listOf(chapter("c1", "The Raven flies at night.", "Another raven waits.")),
            "raven",
        )
        assertEquals(2, hits.size)
        assertEquals(0, hits[0].blockIndex)
        assertEquals(4, hits[0].charStart)
        assertEquals(9, hits[0].charEnd)
        assertTrue(hits[1].snippet.contains("raven"))
    }

    @Test fun ignoresQueriesShorterThanTwoChars() {
        val hits = NovelSearchEngine.search(listOf(chapter("c1", "raven")), "r")
        assertTrue(hits.isEmpty())
    }

    @Test fun skipsImageBlocksAndReportsChapterMetadata() {
        val content = NovelChapterContent(
            siteId = SiteId.of("copynovel"), novelId = "n1", chapterId = "c9",
            title = "终章", url = "https://n.example/c9",
            blocks = listOf(NovelContentBlock.Image("https://img.example/1.jpg"), NovelContentBlock.Paragraph("尾声 raven")),
        )
        val hit = NovelSearchEngine.search(listOf(content), "raven").single()
        assertEquals("c9", hit.chapterId)
        assertEquals("终章", hit.chapterTitle)
        assertEquals(1, hit.blockIndex)
    }
}
