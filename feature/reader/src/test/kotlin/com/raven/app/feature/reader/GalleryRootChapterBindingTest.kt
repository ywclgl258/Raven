package com.raven.app.feature.reader

import android.net.Uri
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S1: a serial root detail shows the pages of one chapter, so the reader must be bound to that
 * chapter identity. A page saved against the bare work id cannot name its chapter and must never
 * be carried onto whichever chapter the catalogue happens to list first.
 */
class GalleryRootChapterBindingTest {

    private val site = SiteId.MANGACOPY
    private val workId = "work"

    private fun chapter(uuid: String) = MediaItem(
        siteId = site,
        id = "$workId:$uuid",
        url = "https://mangacopy.example/comic/$workId/$uuid",
        kind = MediaKind.SERIAL_COMIC,
        title = "第 $uuid 话",
        extra = mapOf("comicId" to workId, "chapterUuid" to uuid),
    )

    /** Root detail: item is the work, pages belong to [loadedUuid] (the plugin's first chapter). */
    private fun rootDetail(loadedUuid: String): GalleryDetail {
        val sample = sampleGalleryDetail(siteId = site, mediaId = workId, pageCount = 40, kind = MediaKind.SERIAL_COMIC)
        return sample.copy(
            item = sample.item.copy(
                id = workId,
                url = "https://mangacopy.example/comic/$workId",
                title = "作品",
                extra = mapOf("comicId" to workId, "chapterUuid" to loadedUuid),
            ),
            chaptersUrl = "https://mangacopy.example/comic/$workId#chapters",
        )
    }

    private fun uiState(
        detail: GalleryDetail,
        chapters: List<MediaItem> = listOf(chapter("A"), chapter("B")),
        progress: ReadingProgress? = null,
        progressByMediaId: Map<String, ReadingProgress> = emptyMap(),
        workSeriesId: String? = workId,
    ) = GalleryDetailUiState(
        siteId = detail.item.siteId,
        mediaId = detail.item.id,
        url = detail.item.url,
        detail = detail,
        chapters = chapters,
        workSeriesId = workSeriesId,
        readingProgress = progress,
        readingProgressByMediaId = progressByMediaId,
    )

    private fun progress(mediaId: String, page: Int, completed: Boolean = false) = ReadingProgress(
        siteId = site,
        mediaId = mediaId,
        url = "https://mangacopy.example/comic/$workId/${mediaId.substringAfter(":")}",
        title = "第 ${mediaId.substringAfter(":")} 话",
        kind = MediaKind.SERIAL_COMIC,
        currentPage = page,
        totalPages = 40,
        updatedAt = 1_700_000_000_000L,
        completed = completed,
        seriesId = workId,
    )

    private class RecordingNavigator : ReaderNavigator {
        data class Open(val mediaId: String, val url: String, val startPage: Int)
        val opens = mutableListOf<Open>()

        override fun openReader(
            siteId: SiteId,
            mediaId: String,
            url: String,
            startPage: Int,
            offlineOnly: Boolean,
            queueToken: String?,
            parent: RavenRoute.ReaderParent?,
        ) {
            opens += Open(mediaId, url, startPage)
        }

        override fun openVideo(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) = Unit
        override fun openTagFeed(siteId: SiteId, tag: TagRef) = Unit
        override fun openAuthorFeed(siteId: SiteId, author: AuthorRef) = Unit
        override fun openTagSearch(tag: TagRef, crossSite: Boolean, sourceSiteId: SiteId?) = Unit
        override fun openAuthorSearch(author: AuthorRef, crossSite: Boolean, sourceSiteId: SiteId?) = Unit
        override fun openSiteAccount(siteId: SiteId) = Unit
        override fun setSystemBarsVisible(visible: Boolean) = Unit
        override fun setReaderBrightness(value: Float) = Unit
        override fun setKeepScreenOn(enabled: Boolean) = Unit
        override fun shareFiles(uris: List<Uri>, mimeType: String, subject: String) = Unit
        override fun navigateBack() = Unit
    }

    @Test
    fun `opening the reader from a serial root binds the chapter its pages belong to`() {
        val detail = rootDetail(loadedUuid = "A")
        val navigator = RecordingNavigator()
        val chapters = listOf(chapter("B"), chapter("A"))
        val navigation = GalleryDetailNavigation(navigator, uiState(detail, chapters), detail, null)

        navigation.openReader(page = 12, offline = false)

        val open = navigator.opens.single()
        assertEquals("$workId:A", open.mediaId)
        assertEquals(chapter("A").url, open.url)
        assertEquals(12, open.startPage)
    }

    @Test
    fun `a chapter scoped detail keeps its own identity and a photo set stays untouched`() {
        val chapterDetail = rootDetail(loadedUuid = "A").let { sample ->
            sample.copy(item = sample.item.copy(id = "$workId:A", extra = mapOf("comicId" to workId, "chapterUuid" to "A")))
        }
        val chapterNav = RecordingNavigator()
        GalleryDetailNavigation(chapterNav, uiState(chapterDetail), chapterDetail, null)
            .openReader(page = 3, offline = false)
        assertEquals("$workId:A", chapterNav.opens.single().mediaId)

        val photo = sampleGalleryDetail(siteId = site, mediaId = "photo-set", pageCount = 12, kind = MediaKind.PHOTO)
        val photoNav = RecordingNavigator()
        GalleryDetailNavigation(
            photoNav,
            uiState(photo, chapters = emptyList(), workSeriesId = null),
            photo,
            null,
        ).openReader(page = 5, offline = false)
        assertEquals("photo-set", photoNav.opens.single().mediaId)
    }

    @Test
    fun `chapter scoped progress resumes that exact chapter even when another chapter is displayed`() {
        val detail = rootDetail(loadedUuid = "B")
        val state = uiState(
            detail = detail,
            chapters = listOf(chapter("B"), chapter("A")),
            progressByMediaId = mapOf("$workId:A" to progress("$workId:A", 12)),
        )

        val target = state.resumeTarget

        assertEquals("$workId:A", target?.item?.id)
        assertEquals(12, target?.startPage)
        assertFalse(state.resumeNeedsChapterPick)
    }

    @Test
    fun `a legacy work level page is never carried onto the displayed chapter`() {
        val detail = rootDetail(loadedUuid = "B")
        // Older builds stored the page against the bare work id.
        val state = uiState(
            detail = detail,
            chapters = listOf(chapter("B"), chapter("A")),
            progressByMediaId = mapOf(workId to progress(workId, 12).copy(seriesId = workId)),
        )

        assertNull("the page cannot name its chapter", state.resumeTarget)
        assertTrue("the user must pick a chapter instead", state.resumeNeedsChapterPick)
        assertEquals("开始阅读", state.primaryCtaLabel)
    }

    @Test
    fun `a completed chapter scoped record does not resurrect an older page`() {
        val detail = rootDetail(loadedUuid = "B")
        val state = uiState(
            detail = detail,
            progressByMediaId = mapOf(
                "$workId:A" to progress("$workId:A", 12, completed = true),
                "$workId:B" to progress("$workId:B", 40, completed = true),
            ),
        )

        val target = state.resumeTarget
        assertTrue(target?.completed == true)
        assertEquals(1, target?.startPage)
    }

}
