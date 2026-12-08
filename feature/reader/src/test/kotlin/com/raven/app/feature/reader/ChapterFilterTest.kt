package com.raven.app.feature.reader

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterFilterTest {

    private fun chapter(id: String) = MediaItem(
        siteId = SiteId.MANGACOPY,
        id = id,
        url = "https://mangacopy.example/$id",
        kind = MediaKind.SERIAL_COMIC,
        title = id,
    )

    private val chapters = listOf(chapter("c1"), chapter("c2"), chapter("c3"), chapter("c4"))

    private val readState = ChapterPickerReadState(
        progressByMediaId = mapOf(
            "c1" to ReadingProgress(
                siteId = SiteId.MANGACOPY, mediaId = "c1", url = "u1", title = "c1",
                kind = MediaKind.SERIAL_COMIC, currentPage = 5, totalPages = 5, updatedAt = 0L, completed = true,
            ),
            "c2" to ReadingProgress(
                siteId = SiteId.MANGACOPY, mediaId = "c2", url = "u2", title = "c2",
                kind = MediaKind.SERIAL_COMIC, currentPage = 2, totalPages = 5, updatedAt = 0L, completed = false,
            ),
        ),
        downloadedMediaIds = setOf("c2", "c4"),
    )

    @Test
    fun `all keeps every chapter in original order`() {
        assertEquals(chapters, filterChapters(chapters, ChapterFilter.ALL, readState))
    }

    @Test
    fun `unread keeps unfinished and untouched chapters`() {
        assertEquals(listOf("c2", "c3", "c4"), filterChapters(chapters, ChapterFilter.UNREAD, readState).map { it.id })
    }

    @Test
    fun `read keeps only completed chapters`() {
        assertEquals(listOf("c1"), filterChapters(chapters, ChapterFilter.READ, readState).map { it.id })
    }

    @Test
    fun `downloaded keeps completed offline chapters`() {
        assertEquals(listOf("c2", "c4"), filterChapters(chapters, ChapterFilter.DOWNLOADED, readState).map { it.id })
    }

    @Test
    fun `read state reports download and completion independently`() {
        assertEquals(true, readState.isDownloaded("c4"))
        assertEquals(false, readState.isCompleted("c4"))
        assertEquals(true, readState.isCompleted("c1"))
        assertEquals(false, readState.isDownloaded("c1"))
    }
}
