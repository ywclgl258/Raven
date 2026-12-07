package com.raven.app.feature.reader

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterBatchSelectionTest {
    private fun chapter(id: String) = MediaItem(
        siteId = SiteId.of("mangacopy"), id = id, url = "https://m.example/$id",
        kind = MediaKind.SERIAL_COMIC, title = id,
    )

    private val chapters = listOf(chapter("c1"), chapter("c2"), chapter("c3"), chapter("c4"), chapter("c5"), chapter("c6"), chapter("c7"))

    @Test fun takesChaptersStrictlyAfterCurrentUpToLimit() {
        assertEquals(listOf("c3", "c4", "c5", "c6", "c7"), selectChapterBatch(chapters, "c2").map { it.id })
        assertEquals(listOf("c3", "c4"), selectChapterBatch(chapters, "c2", limit = 2).map { it.id })
    }

    @Test fun fallsBackToStartForUnknownCurrent() {
        assertEquals(listOf("c1", "c2", "c3"), selectChapterBatch(chapters, "missing", limit = 3).map { it.id })
    }

    @Test fun returnsEmptyAtTailOrInvalidLimit() {
        assertTrue(selectChapterBatch(chapters, "c7").isEmpty())
        assertTrue(selectChapterBatch(chapters, "c1", limit = 0).isEmpty())
    }
}
