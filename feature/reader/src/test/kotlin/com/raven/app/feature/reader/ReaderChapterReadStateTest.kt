package com.raven.app.feature.reader

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderChapterReadStateTest {
    private val site = SiteId.of("mangacopy")

    private fun chapter(id: String) = MediaItem(
        siteId = site,
        id = id,
        url = "https://m.example/chapter/$id",
        kind = MediaKind.SERIAL_COMIC,
        title = id,
    )

    private fun progress(item: MediaItem, completed: Boolean) = ReadingProgress(
        siteId = site,
        mediaId = item.id,
        url = item.url,
        title = item.title,
        kind = MediaKind.SERIAL_COMIC,
        currentPage = 10,
        totalPages = 10,
        updatedAt = 0L,
        completed = completed,
    )

    private fun stateOf(
        chapters: List<MediaItem>,
        progressMap: Map<String, ReadingProgress>,
        current: MediaItem?,
    ): ReaderUiState = ReaderUiState(
        siteId = site,
        mediaId = current?.id.orEmpty(),
        url = current?.url.orEmpty(),
        offlineOnly = false,
        isLoading = false,
        chapters = chapters,
        readingProgressByMediaId = progressMap,
    )

    @Test fun marksCompletedAndNextUnreadAfterCurrent() {
        val chapters = listOf(chapter("c1"), chapter("c2"), chapter("c3"))
        val read = stateOf(
            chapters = chapters,
            progressMap = mapOf("c1" to progress(chapters[0], completed = true), "c2" to progress(chapters[1], completed = false)),
            current = chapters[1],
        ).chapterPickerReadState
        assertEquals(true, read.isCompleted("c1"))
        assertEquals("c3", read.nextUnreadChapter?.id)
        assertNull(read.nextUnreadBoundaryLabel)
    }

    @Test fun reportsBoundaryWhenEverythingIsRead() {
        val chapters = listOf(chapter("c1"), chapter("c2"))
        val read = stateOf(
            chapters = chapters,
            progressMap = chapters.associate { it.id to progress(it, completed = true) },
            current = chapters[1],
        ).chapterPickerReadState
        assertNull(read.nextUnreadChapter)
        assertEquals("全部章节已读完", read.nextUnreadBoundaryLabel)
    }

    @Test fun handlesEmptyChapterList() {
        val read = stateOf(chapters = emptyList(), progressMap = emptyMap(), current = null).chapterPickerReadState
        assertNull(read.nextUnreadChapter)
        assertNull(read.nextUnreadBoundaryLabel)
    }
}
