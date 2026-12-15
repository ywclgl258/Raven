package com.raven.app.core.model

import org.junit.Assert.assertEquals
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
}
