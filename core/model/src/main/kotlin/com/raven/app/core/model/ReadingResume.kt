package com.raven.app.core.model

/** Reading-history record normalised for resume dispatch across browse and library entries. */
data class ReadingResumeRecord(
    val siteId: SiteId,
    val kind: MediaKind,
    val mediaId: String,
    val url: String,
    val title: String = "",
    val coverUrl: String = "",
    val currentPage: Int = 1,
    val seriesId: String? = null,
    val seriesTitle: String? = null,
    val seriesUrl: String? = null,
)

/** Navigation target resolved from one persisted reading record. */
sealed interface ReadingResumeTarget {
    data class NovelChapter(val route: RavenRoute.NovelReader) : ReadingResumeTarget
    data class NovelDirectory(val route: RavenRoute.NovelDetail, val notice: String) : ReadingResumeTarget
    data class GalleryPages(
        val siteId: SiteId,
        val mediaId: String,
        val url: String,
        val startPage: Int,
    ) : ReadingResumeTarget
}

const val NOVEL_RESUME_DIRECTORY_NOTICE = "章节记录不完整，已返回目录，请重新选择章节"

fun ReadingProgress.toResumeRecord(): ReadingResumeRecord = ReadingResumeRecord(
    siteId = siteId,
    kind = kind,
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    currentPage = currentPage,
    seriesId = seriesId,
    seriesTitle = seriesTitle,
    seriesUrl = seriesUrl,
)

/**
 * Novels resume by the stable chapter id stored in `mediaId = "<workId>:<chapterId>"`; the
 * persisted chapter ordinal is never reused as an image page or guessed into a chapter.
 * Legacy/incomplete novel records fall back to the directory with a notice.
 */
fun resolveReadingResume(record: ReadingResumeRecord): ReadingResumeTarget {
    if (!record.kind.isNovel) {
        return ReadingResumeTarget.GalleryPages(
            siteId = record.siteId,
            mediaId = record.mediaId,
            url = record.url,
            startPage = record.currentPage.coerceAtLeast(1),
        )
    }
    val seriesId = record.seriesId?.trim()?.takeIf(String::isNotBlank)
    val workId = seriesId ?: record.mediaId.substringBefore(':', missingDelimiterValue = "").takeIf(String::isNotBlank)
    val chapterId = seriesId?.let { id ->
        record.mediaId.takeIf { it.startsWith("$id:") }?.removePrefix("$id:")?.takeIf(String::isNotBlank)
    }
    val novelUrl = record.seriesUrl?.trim()?.takeIf(String::isNotBlank)
    val chapterUrl = record.url.trim()
    val novelTitle = record.seriesTitle?.trim()?.takeIf(String::isNotBlank) ?: record.title
    if (seriesId != null && chapterId != null && novelUrl != null && chapterUrl.isNotBlank()) {
        return ReadingResumeTarget.NovelChapter(
            RavenRoute.NovelReader(
                siteId = record.siteId.value,
                mediaId = seriesId,
                novelUrl = novelUrl,
                chapterId = chapterId,
                chapterUrl = chapterUrl,
                novelTitle = novelTitle,
                coverUrl = record.coverUrl,
            ),
        )
    }
    return ReadingResumeTarget.NovelDirectory(
        route = RavenRoute.NovelDetail(
            siteId = record.siteId.value,
            mediaId = workId ?: record.mediaId,
            url = novelUrl ?: chapterUrl,
            title = novelTitle,
            coverUrl = record.coverUrl,
        ),
        notice = NOVEL_RESUME_DIRECTORY_NOTICE,
    )
}
