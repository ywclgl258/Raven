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

    private fun navigation(navigator: RecordingGalleryNavigator, detail: GalleryDetail, state: GalleryDetailUiState) =
        GalleryDetailNavigation(navigator, state, detail, null) { navigator.chapterPickRequests += 1 }

    @Test
    fun serialWithoutPreviewPagesOffersChapterPickerInsteadOfOpeningAnEmptyReader() {
        val detail = rootDetail("A").copy(pageCount = 0, pages = emptyList())
        val navigator = RecordingGalleryNavigator()
        navigation(navigator, detail, uiState(detail)).openPrimary()
        assertEquals(1, navigator.chapterPickRequests)
        assertTrue(navigator.opens.isEmpty())
    }

    @Test
    fun `opening the reader from a serial root binds the chapter its pages belong to`() {
        val detail = rootDetail(loadedUuid = "A")
        val navigator = RecordingGalleryNavigator()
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
        val chapterNav = RecordingGalleryNavigator()
        GalleryDetailNavigation(chapterNav, uiState(chapterDetail), chapterDetail, null)
            .openReader(page = 3, offline = false)
        assertEquals("$workId:A", chapterNav.opens.single().mediaId)

        val photo = sampleGalleryDetail(siteId = site, mediaId = "photo-set", pageCount = 12, kind = MediaKind.PHOTO)
        val photoNav = RecordingGalleryNavigator()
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
        assertEquals("选择章节继续", state.primaryCtaLabel)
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

    @Test
    fun checkedCatalogueRefreshesChapterUrlsAndRefusesDisappearedChapters() {
        val original = rootDetail("A")
        val detail = original.copy(item = original.item.copy(extra = original.item.extra + ("requireChapterMatch" to "true")))
        val saved = progress("$workId:B", 8).copy(url = "https://old.example/removed")
        val state = uiState(detail, progressByMediaId = mapOf(saved.mediaId to saved))
        assertEquals(chapter("B").url, state.resumeTarget?.item?.url)
        assertEquals(8, state.resumeTarget?.startPage)
        val missing = state.copy(chapters = listOf(chapter("A"), chapter("C")))
        assertNull(missing.resumeTarget)
        assertTrue(missing.resumeNeedsChapterPick)
    }

    @Test
    fun resumeAfterCompletedChapterKeepsTheNextChaptersOwnPage() {
        val detail = rootDetail("A").copy(item = chapter("A"))
        val next = progress("$workId:B", 7)
        val latest = progress("$workId:A", 40, completed = true).copy(updatedAt = next.updatedAt + 1)
        val state = uiState(detail, progressByMediaId = listOf(next, latest).associateBy { it.mediaId })
        val navigator = RecordingGalleryNavigator()
        navigation(navigator, detail, state).openPrimary()
        val opened = navigator.opens.single()
        assertEquals(next.mediaId, opened.mediaId)
        assertEquals(next.currentPage, opened.startPage)
    }

    @Test
    fun chapterProgressSurvivesANewerRootAndOfflineOnlyStaysOnTheDownload() {
        val detail = rootDetail("A").copy(item = chapter("A"))
        val own = progress("$workId:A", 7)
        val state = uiState(
            detail, progress = own,
            progressByMediaId = listOf(own, progress(workId, 12).copy(updatedAt = own.updatedAt + 1)).associateBy { it.mediaId },
        )
        assertEquals(7, state.resumeStartPage)
        assertEquals(7, state.offlineOpenPage)
        val other = progress("$workId:B", 9).copy(updatedAt = own.updatedAt + 2)
        val offline = state.copy(offlineOnly = true, readingProgressByMediaId = state.readingProgressByMediaId + (other.mediaId to other))
        assertEquals(own.mediaId, offline.resumeTarget?.item?.id)
        assertEquals(7, offline.resumeStartPage)
        assertEquals(own, offline.workResumeProgress)
    }

    @Test
    fun ordinaryAlbumWithComicMetadataAndNoCatalogueResumesItsOwnPage() {
        val root = rootDetail("A")
        val album = root.copy(item = root.item.copy(kind = MediaKind.COMIC), chaptersUrl = null)
        val state = uiState(album, chapters = emptyList(), progress = progress(workId, 7).copy(kind = MediaKind.COMIC))
        assertFalse(state.resumeNeedsChapterPick)
        assertEquals(7, state.resumeTarget?.startPage)
        assertEquals(7, state.offlineOpenPage)
    }

    @Test
    fun `a multi chapter root with an unprovable record asks for a chapter instead of replaying its page`() {
        // A catalogue exists, so the picker is a real destination: the automatic resume must not
        // carry the unknown page anywhere, while an explicit tap on the current preview still works.
        val root = rootDetail(loadedUuid = "B")
        val detail = root.copy(item = root.item.copy(extra = mapOf("comicId" to workId)))
        val records = listOf(
            "page twelve" to progress(workId, 12),
            "page one" to progress(workId, 1),
            "finished" to progress(workId, 40, completed = true),
            "no series id" to progress(workId, 12).copy(seriesId = null),
        )
        records.forEach { (label, record) ->
            val navigator = RecordingGalleryNavigator()
            val state = uiState(detail, progressByMediaId = mapOf(workId to record))
            assertNull("$label cannot name its chapter", state.resumeTarget)
            assertTrue("$label must ask for a chapter", state.resumeNeedsChapterPick)
            assertEquals("$label starts its own page at the first page", 1, state.resumeStartPage)
            assertEquals("$label starts its download at the first page", 1, state.offlineOpenPage)

            val navigation = navigation(navigator, detail, state)
            navigation.openPrimary()
            assertEquals(1, navigator.chapterPickRequests)
            assertTrue(navigator.opens.isEmpty())
            navigation.openReader(page = 12, offline = false)

            val open = navigator.opens.single()
            assertEquals("$label keeps the root key", workId, open.mediaId)
            assertEquals("$label preserves the explicitly selected preview page", 12, open.startPage)
        }
    }

    @Test
    fun `explicit preview page on a bound root takes precedence over old history`() {
        val detail = rootDetail(loadedUuid = "A")
        val navigator = RecordingGalleryNavigator()
        val state = uiState(
            detail = detail,
            chapters = listOf(chapter("B"), chapter("A")),
            progressByMediaId = mapOf(workId to progress(workId, 12)),
        )

        navigation(navigator, detail, state).openReader(page = 12, offline = false)

        val open = navigator.opens.single()
        assertEquals("$workId:A", open.mediaId)
        assertEquals("an explicit preview tap stays on the page the user pointed at", 12, open.startPage)
        assertEquals(0, navigator.chapterPickRequests)
    }

    @Test
    fun `a single chapter serial root opens its only chapter even without a chapters url`() {
        // Copy / Hipmh / Baozimh expose a single-chapter work as a serial root without chaptersUrl.
        val root = sampleGalleryDetail(siteId = SiteId.MANGACOPY, mediaId = workId, pageCount = 20, kind = MediaKind.SERIAL_COMIC)
        val detail = root.copy(
            item = root.item.copy(
                id = workId,
                url = "https://mangacopy.example/comic/$workId",
                extra = mapOf("comicId" to workId, "chapterUuid" to "only"),
            ),
            chaptersUrl = null,
        )
        val navigator = RecordingGalleryNavigator()
        val state = uiState(
            detail = detail,
            chapters = listOf(chapter("only")),
            progressByMediaId = mapOf(workId to progress(workId, 12)),
        )
        assertFalse("the single chapter has no picker", state.resumeNeedsChapterPick)

        navigation(navigator, detail, state).openReader(page = 7, offline = false)

        val open = navigator.opens.single()
        assertEquals("$workId:only", open.mediaId)
        assertEquals(7, open.startPage)
    }

    @Test
    fun `a baozimh root binds its displayed chapter by work scoped slot only`() {
        val root = sampleGalleryDetail(siteId = SiteId.BAOZIMH, mediaId = workId, pageCount = 20, kind = MediaKind.SERIAL_COMIC)
        val detail = root.copy(
            item = root.item.copy(
                id = workId,
                url = "https://baozimh.example/comic/$workId",
                extra = mapOf("comicId" to workId, "chapterSlot" to "0_1"),
            ),
            chaptersUrl = "https://baozimh.example/comic/$workId#chapters",
        )
        val slotChapter = MediaItem(
            siteId = SiteId.BAOZIMH,
            id = "$workId:0_1",
            url = "https://baozimh.example/comic/chapter/$workId/0_1.html",
            kind = MediaKind.SERIAL_COMIC,
            title = "第 1 话",
            extra = mapOf("comicId" to workId, "chapterSlot" to "0_1"),
        )
        val foreign = slotChapter.copy(id = "other:0_1", extra = mapOf("comicId" to "other", "chapterSlot" to "0_1"))
        val navigator = RecordingGalleryNavigator()
        val state = uiState(detail, chapters = listOf(foreign, slotChapter))

        navigation(navigator, detail, state).openReader(page = 1, offline = false)

        assertEquals("a foreign work's identical slot is not this chapter", "$workId:0_1", navigator.opens.single().mediaId)
    }

    @Test
    fun `an offline only screen keeps the root key and never rebinds to a chapter copy`() {
        val detail = rootDetail(loadedUuid = "A")
        val navigator = RecordingGalleryNavigator()
        val state = uiState(
            detail = detail,
            chapters = listOf(chapter("A"), chapter("B")),
            progressByMediaId = mapOf(workId to progress(workId, 12)),
        ).copy(offlineOnly = true)

        navigation(navigator, detail, state).openReader(page = 12, offline = false)

        val open = navigator.opens.single()
        assertEquals("the downloaded copy lives under the root key", workId, open.mediaId)
        assertEquals("the explicit page on this copy is kept", 12, open.startPage)
        assertTrue(open.offlineOnly)
    }

    @Test
    fun `the root copy and a chapter copy stay on their own keys`() {
        val detail = rootDetail(loadedUuid = "A")
        val navigator = RecordingGalleryNavigator()
        val state = uiState(
            detail = detail,
            chapters = listOf(chapter("A"), chapter("B")),
            progressByMediaId = mapOf(
                workId to progress(workId, 12),
                "$workId:B" to progress("$workId:B", 7),
            ),
        )
        val navigation = navigation(navigator, detail, state)

        navigation.openReader(page = 12, offline = true)
        navigation.openChapter(chapter("B"))

        assertEquals(listOf(workId, "$workId:B"), navigator.opens.map { it.mediaId })
        assertEquals(listOf(12, 7), navigator.opens.map { it.startPage })
        assertTrue("the explicit offline copy is offline only", navigator.opens.first().offlineOnly)
        assertFalse("a chapter copy opens through the normal path", navigator.opens.last().offlineOnly)
    }

    @Test
    fun `a hipmh bare hid chapter record resumes its own chapter instead of a directory`() {
        val hid = "bTo3MjQ0LWM6MTM3MjE-NzI0NDoxLjAw"
        val detail = rootDetail(loadedUuid = "A")
        val record = ReadingProgress(
            siteId = site,
            mediaId = hid,
            url = "https://reader.hipmh.top/chapter/$hid",
            title = "第 3 话",
            kind = MediaKind.SERIAL_COMIC,
            currentPage = 12,
            totalPages = 40,
            updatedAt = 1_700_000_000_000L,
            seriesId = workId,
        )
        val state = uiState(detail, progressByMediaId = mapOf(hid to record))

        assertFalse("a bare HID under a known work id is a chapter", state.resumeNeedsChapterPick)
        val target = requireNotNull(state.resumeTarget)
        assertEquals(hid, target.item.id)
        assertEquals(12, target.startPage)

        val navigator = RecordingGalleryNavigator()
        navigation(navigator, detail, state).openPrimary()
        assertEquals(hid, navigator.opens.single().mediaId)
        assertEquals(12, navigator.opens.single().startPage)
    }
}

internal class RecordingGalleryNavigator : ReaderNavigator {
    data class Open(val mediaId: String, val url: String, val startPage: Int, val offlineOnly: Boolean)
    val opens = mutableListOf<Open>()
    var chapterPickRequests = 0

    override fun openReader(
        siteId: SiteId,
        mediaId: String,
        url: String,
        startPage: Int,
        offlineOnly: Boolean,
        queueToken: String?,
        parent: RavenRoute.ReaderParent?,
    ) {
        opens += Open(mediaId, url, startPage, offlineOnly)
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
