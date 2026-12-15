package com.raven.app.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingResumeTest {
    private val site = SiteId.COPYNOVEL
    private val novelUrl = "https://example.test/book/overlord"
    private val chapterUrl = "$novelUrl/chapter/2"

    private fun novelRecord(
        mediaId: String = "overlord:ch2",
        url: String = chapterUrl,
        seriesId: String? = "overlord",
        seriesUrl: String? = novelUrl,
        currentPage: Int = 2,
        title: String = "第二章 中段",
    ) = ReadingResumeRecord(
        siteId = site,
        kind = MediaKind.NOVEL,
        mediaId = mediaId,
        url = url,
        title = title,
        coverUrl = "https://example.test/cover.jpg",
        currentPage = currentPage,
        seriesId = seriesId,
        seriesTitle = "不死者之王",
        seriesUrl = seriesUrl,
    )

    @Test
    fun `novel chapter record resumes the persisted chapter instead of guessing from page number`() {
        val target = resolveReadingResume(novelRecord(currentPage = 2))
        assertEquals(
            ReadingResumeTarget.NovelChapter(
                RavenRoute.NovelReader(
                    siteId = site.value,
                    mediaId = "overlord",
                    novelUrl = novelUrl,
                    chapterId = "ch2",
                    chapterUrl = chapterUrl,
                    novelTitle = "不死者之王",
                    coverUrl = "https://example.test/cover.jpg",
                ),
            ),
            target,
        )
    }

    @Test
    fun `missing chapter identity falls back to the directory with a notice`() {
        val noChapterId = resolveReadingResume(novelRecord(mediaId = "overlord"))
        assertTrue(noChapterId is ReadingResumeTarget.NovelDirectory)
        val directory = noChapterId as ReadingResumeTarget.NovelDirectory
        assertEquals(RavenRoute.NovelDetail(site.value, "overlord", novelUrl, "不死者之王", "https://example.test/cover.jpg"), directory.route)
        assertEquals(NOVEL_RESUME_DIRECTORY_NOTICE, directory.notice)

        val noChapterUrl = resolveReadingResume(novelRecord(url = ""))
        assertTrue(noChapterUrl is ReadingResumeTarget.NovelDirectory)
        assertEquals("overlord", (noChapterUrl as ReadingResumeTarget.NovelDirectory).route.mediaId)
    }

    @Test
    fun `legacy novel record without series metadata returns to the directory`() {
        val legacy = resolveReadingResume(
            novelRecord(mediaId = "overlord", url = novelUrl, seriesId = null, seriesUrl = null, currentPage = 2),
        )
        assertTrue(legacy is ReadingResumeTarget.NovelDirectory)
        val directory = legacy as ReadingResumeTarget.NovelDirectory
        assertEquals("overlord", directory.route.mediaId)
        assertEquals(novelUrl, directory.route.url)
        assertEquals(NOVEL_RESUME_DIRECTORY_NOTICE, directory.notice)

        val legacyChapter = resolveReadingResume(
            novelRecord(mediaId = "overlord:ch2", url = chapterUrl, seriesId = null, seriesUrl = null, currentPage = 2),
        )
        assertTrue(legacyChapter is ReadingResumeTarget.NovelDirectory)
    }

    @Test
    fun `legacy chapter id without series metadata falls back with the work id only`() {
        val legacyChapter = resolveReadingResume(
            novelRecord(mediaId = "overlord:ch2", url = chapterUrl, seriesId = null, seriesUrl = null, currentPage = 2),
        )
        assertTrue(legacyChapter is ReadingResumeTarget.NovelDirectory)
        val directory = legacyChapter as ReadingResumeTarget.NovelDirectory
        assertEquals("overlord", directory.route.mediaId)
        assertEquals(chapterUrl, directory.route.url)
        assertEquals(NOVEL_RESUME_DIRECTORY_NOTICE, directory.notice)
    }

    @Test
    fun `browse and library normalised records resolve to the same target`() {
        val progress = ReadingProgress(
            siteId = site,
            mediaId = "overlord:ch2",
            url = chapterUrl,
            title = "第二章 中段",
            kind = MediaKind.NOVEL,
            currentPage = 2,
            totalPages = 5,
            updatedAt = 3_000L,
        )
        val browseRecord = progress.toResumeRecord()
        val libraryRecord = ReadingResumeRecord(
            siteId = progress.siteId,
            kind = progress.kind,
            mediaId = progress.mediaId,
            url = progress.url,
            title = progress.workTitle,
            coverUrl = progress.coverUrl,
            currentPage = progress.currentPage.coerceAtLeast(1),
            seriesId = progress.seriesId,
            seriesTitle = progress.workTitle,
            seriesUrl = progress.seriesUrl,
        )
        assertEquals(resolveReadingResume(browseRecord), resolveReadingResume(libraryRecord))
        assertEquals(
            ReadingResumeTarget.NovelDirectory(
                RavenRoute.NovelDetail(site.value, "overlord", chapterUrl, "第二章 中段", ""),
                NOVEL_RESUME_DIRECTORY_NOTICE,
            ),
            resolveReadingResume(libraryRecord),
        )
    }

    @Test
    fun `novel reader route maps to the directory route with its identity and notice`() {
        val route = RavenRoute.NovelReader(
            siteId = site.value,
            mediaId = "overlord",
            novelUrl = novelUrl,
            chapterId = "ch2",
            chapterUrl = chapterUrl,
            novelTitle = "不死者之王",
            coverUrl = "https://example.test/cover.jpg",
        )
        assertEquals(
            RavenRoute.NovelDetail(
                siteId = site.value,
                mediaId = "overlord",
                url = novelUrl,
                title = "不死者之王",
                coverUrl = "https://example.test/cover.jpg",
                notice = NOVEL_RESUME_DIRECTORY_NOTICE,
            ),
            route.toDirectoryRoute(NOVEL_RESUME_DIRECTORY_NOTICE),
        )
    }

    @Test
    fun `positional copynovel chapter ids are recognised as unresolvable identities`() {
        assertTrue(isPositionalNovelChapterId("1-last"))
        assertFalse(isPositionalNovelChapterId("1-e5"))
        assertFalse(isPositionalNovelChapterId("2"))
    }

    @Test
    fun `chapter address matching accepts a container volume and still rejects sibling chapters`() {
        assertTrue(novelChapterAddressMatches("7-e0", "7-e0"))
        assertTrue(novelChapterAddressMatches("7", "7-e0"))
        assertTrue(novelChapterAddressMatches("7", "7-e12"))
        assertFalse(novelChapterAddressMatches("7-e2", "7-e1"))
        assertFalse(novelChapterAddressMatches("7-e2", "7-e20"))
        assertFalse(novelChapterAddressMatches("7-last", "7-e0"))
        assertFalse(novelChapterAddressMatches("8", "7-e0"))
        assertFalse(novelChapterAddressMatches(null, "7-e0"))
    }

    @Test
    fun `ordinary comic keeps the image reader and page position`() {
        val target = resolveReadingResume(
            ReadingResumeRecord(
                siteId = SiteId.NHENTAI,
                kind = MediaKind.COMIC,
                mediaId = "g1",
                url = "https://nhentai.net/g/1/",
                title = "Comic",
                currentPage = 7,
            ),
        )
        assertEquals(
            ReadingResumeTarget.GalleryPages(SiteId.NHENTAI, "g1", "https://nhentai.net/g/1/", 7),
            target,
        )
    }

    @Test
    fun `serial root records without a provable chapter open the work directory`() {
        // The old build saved the page against the bare work id, so the chapter is unknown.
        val root = ReadingResumeRecord(
            siteId = SiteId.MANGACOPY,
            kind = MediaKind.SERIAL_COMIC,
            mediaId = "parent-comic",
            url = "https://mangacopy.example/comic/parent",
            title = "Parent",
            currentPage = 12,
            seriesId = "parent-comic",
            seriesUrl = "https://mangacopy.example/comic/parent",
        )
        assertEquals(
            ReadingResumeTarget.GalleryDirectory(
                siteId = SiteId.MANGACOPY,
                mediaId = "parent-comic",
                url = "https://mangacopy.example/comic/parent",
            ),
            resolveReadingResume(root),
        )

        // A page-1 or completed root history is equally unable to name its chapter.
        assertEquals(
            ReadingResumeTarget.GalleryDirectory(SiteId.MANGACOPY, "parent-comic", "https://mangacopy.example/comic/parent"),
            resolveReadingResume(root.copy(currentPage = 1)),
        )

        // A serial record with no series id and no work:chapter shape cannot name a chapter either.
        assertEquals(
            ReadingResumeTarget.GalleryDirectory(SiteId.MANGACOPY, "parent-comic", "https://mangacopy.example/comic/parent"),
            resolveReadingResume(root.copy(seriesId = null, seriesUrl = null)),
        )
        assertEquals(
            ReadingResumeTarget.GalleryDirectory(SiteId.MANGACOPY, "parent-comic", "https://mangacopy.example/comic/parent"),
            resolveReadingResume(root.copy(seriesId = "  ")),
        )
    }

    @Test
    fun `serial chapter records keep resuming their exact chapter`() {
        val chapter = ReadingResumeRecord(
            siteId = SiteId.MANGACOPY,
            kind = MediaKind.SERIAL_COMIC,
            mediaId = "parent-comic:uuid-a",
            url = "https://mangacopy.example/comic/parent/chapter/uuid-a",
            title = "Chapter A",
            currentPage = 12,
            seriesId = "parent-comic",
            seriesUrl = "https://mangacopy.example/comic/parent",
        )
        assertEquals(
            ReadingResumeTarget.GalleryPages(SiteId.MANGACOPY, "parent-comic:uuid-a", chapter.url, 12),
            resolveReadingResume(chapter),
        )

        // The compatible legacy work:chapter shape without a series id still names its chapter.
        assertEquals(
            ReadingResumeTarget.GalleryPages(SiteId.MANGACOPY, "parent-comic:uuid-a", chapter.url, 12),
            resolveReadingResume(chapter.copy(seriesId = null, seriesUrl = null)),
        )

        // Ordinary photo sets keep their own identity and page.
        assertEquals(
            ReadingResumeTarget.GalleryPages(SiteId.EVERIA, "set-1", "https://everia.club/set-1", 4),
            resolveReadingResume(
                chapter.copy(
                    siteId = SiteId.EVERIA,
                    kind = MediaKind.PHOTO,
                    mediaId = "set-1",
                    url = "https://everia.club/set-1",
                    currentPage = 4,
                    seriesId = null,
                    seriesUrl = null,
                ),
            ),
        )
    }
    @Test
    fun `a stale mangacopy root record never replays its page onto the first chapter`() {
        // Real shape: /comic/<work> for the work and /comic/<work>/chapter/<uuid> per chapter.
        val work = "zhanhuoxiaoyanxiadehailaer"
        val workUrl = "https://www.mangacopy.com/comic/$work"
        val root = ReadingResumeRecord(
            siteId = SiteId.MANGACOPY,
            kind = MediaKind.SERIAL_COMIC,
            mediaId = work,
            url = workUrl,
            title = "战火硝烟下的海拉尔",
            currentPage = 12,
            seriesId = work,
            seriesUrl = workUrl,
        )
        val target = resolveReadingResume(root)
        assertEquals(ReadingResumeTarget.GalleryDirectory(SiteId.MANGACOPY, work, workUrl), target)
        assertFalse("page 12 must not be replayed onto whichever chapter comes first", target is ReadingResumeTarget.GalleryPages)
    }

    @Test
    fun `a stale relamanhua root record opens the work directory while a saved chapter keeps its page`() {
        // Real shape: the work lives under /comic/<pathWord>, chapters under /v2h5/comicContent/.
        val work = "jiatingjiaoshi"
        val workUrl = "https://m.relamanhua.org/comic/$work"
        val root = ReadingResumeRecord(
            siteId = SiteId.RELAMANHUA,
            kind = MediaKind.SERIAL_COMIC,
            mediaId = work,
            url = workUrl,
            title = "家庭教师",
            currentPage = 12,
            seriesId = work,
            seriesUrl = workUrl,
        )
        assertEquals(ReadingResumeTarget.GalleryDirectory(SiteId.RELAMANHUA, work, workUrl), resolveReadingResume(root))

        val chapterUrl = "https://m.relamanhua.org/v2h5/comicContent/$work/ch-uuid-a"
        assertEquals(
            ReadingResumeTarget.GalleryPages(SiteId.RELAMANHUA, "$work:ch-uuid-a", chapterUrl, 12),
            resolveReadingResume(root.copy(mediaId = "$work:ch-uuid-a", url = chapterUrl)),
        )
    }

    @Test
    fun `a hipmh bare hid chapter resumes its own address under a known work id`() {
        // Real shape: the chapter list and detail both expose id = chapter.hid, and the work id is
        // the separate mid carried as comicId. The chapter id is stable, so it is resumed as-is.
        val mid = "bTo3MjQ0-LWM6MTM3MjE"
        val hid = "bTo3MjQ0LWM6MTM3MjE-NzI0NDoxLjAw"
        val chapterUrl = "https://reader.hipmh.top/chapter/$hid"
        val record = ReadingResumeRecord(
            siteId = SiteId.HIPMH,
            kind = MediaKind.SERIAL_COMIC,
            mediaId = hid,
            url = chapterUrl,
            title = "第 3 话",
            currentPage = 12,
            seriesId = mid,
            seriesUrl = "https://m.hipmh.com/works/$mid#chapters",
        )
        assertEquals(
            ReadingResumeTarget.GalleryPages(SiteId.HIPMH, hid, chapterUrl, 12),
            resolveReadingResume(record),
        )
        assertEquals(hid, record.provenChapterId())
        assertEquals(mid, record.serialWorkId())
    }

    @Test
    fun `an explicit work id plus a foreign prefix or a blank side is never proof`() {
        val base = ReadingResumeRecord(
            siteId = SiteId.HIPMH,
            kind = MediaKind.SERIAL_COMIC,
            mediaId = "work",
            url = "https://m.hipmh.com/works/work",
            currentPage = 12,
            seriesId = "work",
            seriesUrl = "https://m.hipmh.com/works/work#chapters",
        )
        val unprovable = listOf(
            "the bare work key" to base,
            "a foreign prefix" to base.copy(mediaId = "other:chapter"),
            "a blank legacy work id" to base.copy(seriesId = null, mediaId = "  :chapter"),
            "a blank chapter side" to base.copy(mediaId = "work:"),
            "a colon-free blank chapter id" to base.copy(mediaId = " "),
        )
        unprovable.forEach { (label, record) ->
            assertNull(label, record.provenChapterId())
            assertTrue(label, resolveReadingResume(record) is ReadingResumeTarget.GalleryDirectory)
        }
        // Without any series id only a real work:chapter composite names its chapter.
        val legacyComposite = base.copy(seriesId = null, seriesUrl = null, mediaId = "work:chapter")
        assertEquals("chapter", legacyComposite.provenChapterId())
        assertNull("a blank chapter side", base.copy(seriesId = null, mediaId = "work:").provenChapterId())
        assertNull("a lead-only colon", base.copy(seriesId = null, mediaId = ":chapter").provenChapterId())
        // An explicit stable id is used verbatim: it is never trimmed into a different identity.
        val padded = base.copy(seriesId = " work ")
        assertEquals("work", padded.provenChapterId())
        assertEquals(" work ", padded.serialWorkId())
    }

    @Test
    fun `a bare chapter id without any work id is not guessed into the directory of another work`() {
        // Guazi chapters carry no comicId, so the record cannot prove the work or the chapter.
        val record = ReadingResumeRecord(
            siteId = SiteId.GUAZIMANHUA,
            kind = MediaKind.SERIAL_COMIC,
            mediaId = "ch-1",
            url = "https://www.guazimanhua.com/chapter/ch-1",
            title = "第 1 话",
            currentPage = 12,
        )
        assertNull(record.provenChapterId())
        assertEquals(
            ReadingResumeTarget.GalleryDirectory(SiteId.GUAZIMANHUA, "ch-1", record.url),
            resolveReadingResume(record),
        )
    }
}
