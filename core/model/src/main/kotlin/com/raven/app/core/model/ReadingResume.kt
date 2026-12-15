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

    /**
     * The record cannot name the chapter its page belongs to (a serial work saved against the bare
     * work id, or an identity that is not a `work:chapter` address). Replaying that page onto
     * whichever chapter the catalogue lists first would land the reader in the wrong chapter, so
     * the work directory is opened instead and the screen asks for an explicit chapter.
     */
    data class GalleryDirectory(
        val siteId: SiteId,
        val mediaId: String,
        val url: String,
    ) : ReadingResumeTarget
}

const val NOVEL_RESUME_DIRECTORY_NOTICE = "章节记录不完整，已返回目录，请重新选择章节"

/** Shown whenever a serial record cannot name its chapter, so the reader picks one explicitly. */
const val SERIAL_RESUME_CHAPTER_PICK_NOTICE = "旧阅读记录无法确定章节，请选择要读的章节"

/**
 * Some sites address a position instead of a stored chapter (Copynovel's `<volume>-last`). Such an
 * identity cannot be compared with the returned chapter id and must never trigger a missing report.
 */
fun isPositionalNovelChapterId(chapterId: String): Boolean = chapterId.endsWith(POSITIONAL_CHAPTER_SUFFIX)

/**
 * True when [loadedId] addresses the requested chapter address: the same stored chapter id, or a
 * member of a container address. Copynovel links may address a whole volume (`/volume/7`), whose
 * first chapter is the stored id `7-e0`; that is the requested content, not a different chapter.
 * A stale chapter id (`7-e2` resolving to `7-e1`) is a sibling, so it never matches.
 */
fun novelChapterAddressMatches(requestedId: String?, loadedId: String): Boolean {
    val requested = requestedId?.takeIf(String::isNotBlank) ?: return false
    if (requested == loadedId) return true
    if (isPositionalNovelChapterId(requested)) return false
    return loadedId.startsWith("$requested-")
}

private const val POSITIONAL_CHAPTER_SUFFIX = "-last"

fun RavenRoute.NovelReader.toDirectoryRoute(notice: String = ""): RavenRoute.NovelDetail = RavenRoute.NovelDetail(
    siteId = siteId,
    mediaId = mediaId,
    url = novelUrl,
    title = novelTitle,
    coverUrl = coverUrl,
    notice = notice,
)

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
 * Work identity of this record, mirroring [ReadingProgress.workId]: the explicit series id when the
 * record carries one, else the legacy `work:chapter` prefix, else the media id itself. Stable ids
 * are used verbatim — an explicit series id is never trimmed or rewritten into another identity.
 */
private fun ReadingResumeRecord.workIdentity(): String {
    seriesId?.takeIf { it.isNotBlank() }?.let { return it }
    val separator = mediaId.indexOf(':')
    return if (separator > 0 && kind.isSerialComic) mediaId.substring(0, separator) else mediaId
}

/** Work identity this serial record belongs to, for opening its directory. */
fun ReadingResumeRecord.serialWorkId(): String = workIdentity()

/**
 * The chapter this serial record provably addresses, or null when it cannot name one.
 *
 * Two persisted encodings are proof, and nothing else is:
 * - an explicit [ReadingResumeRecord.seriesId] identical to the media id is the bare work id, so the
 *   chapter is unknown; with a legacy `work:chapter` media id the suffix must be non-blank;
 * - an explicit series id plus a *different* colon-free media id is that work's stable chapter id
 *   (Hipmh stores `mediaId = chapter HID`, `seriesId = mid`), which resumes by its own address;
 * - without a series id, only a non-blank `work:chapter` composite is proof.
 *
 * A foreign prefix under an explicit series id, a blank side, a bare work key or any other shape is
 * not proof: callers open the work directory instead of guessing a chapter from names, ordering,
 * numbers, suffixes or URLs.
 */
fun ReadingResumeRecord.provenChapterId(): String? {
    if (!kind.isSerialComic) return null
    val series = seriesId?.takeIf { it.isNotBlank() }
    if (series != null) {
        if (mediaId == series) return null
        if (mediaId.startsWith("$series:")) {
            return mediaId.removePrefix("$series:").takeIf { it.isNotBlank() }
        }
        return mediaId.takeIf { it.isNotBlank() && ':' !in it }
    }
    val separator = mediaId.indexOf(':')
    if (separator <= 0 || separator == mediaId.lastIndex) return null
    return mediaId.substring(separator + 1).takeIf { it.isNotBlank() }
}

/**
 * Novels resume by the stable chapter id stored in `mediaId = "<workId>:<chapterId>"`; the
 * persisted chapter ordinal is never reused as an image page or guessed into a chapter.
 * Legacy/incomplete novel records fall back to the directory with a notice.
 */
fun resolveReadingResume(record: ReadingResumeRecord): ReadingResumeTarget {
    if (!record.kind.isNovel) {
        return if (record.kind.isSerialComic && record.provenChapterId() == null) {
            ReadingResumeTarget.GalleryDirectory(
                siteId = record.siteId,
                mediaId = record.serialWorkId(),
                url = record.seriesUrl?.trim()?.takeIf(String::isNotBlank) ?: record.url,
            )
        } else {
            ReadingResumeTarget.GalleryPages(
                siteId = record.siteId,
                mediaId = record.mediaId,
                url = record.url,
                startPage = record.currentPage.coerceAtLeast(1),
            )
        }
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
