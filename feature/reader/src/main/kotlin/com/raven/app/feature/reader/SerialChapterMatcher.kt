package com.raven.app.feature.reader

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.provenChapterId
import com.raven.app.core.model.toResumeRecord
import com.raven.app.core.model.workId

/** Match the work history's ordering for the displayed chapter and its primary action. */
internal fun Sequence<ReadingProgress>.latestSerialChapter(siteId: SiteId, work: String): ReadingProgress? =
    filter { it.siteId == siteId && it.workId == work && it.currentPage > 0 && it.toResumeRecord().provenChapterId() != null }
        .maxWithOrNull(compareBy(ReadingProgress::updatedAt, ReadingProgress::mediaId))

internal val MediaItem.chapterRestriction: String?
    get() = if (extra["chapterRestricted"] == "true") {
        extra["accessLabel"]?.takeIf(String::isNotBlank) ?: "本章受限"
    } else null

internal data class ChapterPickerCurrentTarget(
    val currentChapterId: String,
    val currentChapterUrl: String,
    val currentChapterHints: List<String>,
) {
    fun matches(chapter: MediaItem) =
        isMatchingSerialChapter(chapter, currentChapterId, currentChapterUrl, currentChapterHints)
}

internal fun MediaItem.chapterTarget(
    mediaId: String = id,
    chapterUrl: String = extra["chapterUrl"].orEmpty(),
): ChapterPickerCurrentTarget {
    val owner = extra["comicId"]
    val slot = extra["chapterSlot"]?.takeIf { it.isNotBlank() }
    // A slot like 0_1 is only unique inside the work. Never compare its bare suffix.
    val target = if (owner == mediaId && owner.isNotBlank() && slot != null) "$owner:$slot" else mediaId
    return ChapterPickerCurrentTarget(target, chapterUrl, listOf(id) + serialChapterHints(this))
}

internal fun ReaderUiState.chapterTarget(chapter: SerialStripChapter? = activeStripChapter): ChapterPickerCurrentTarget? {
    val item = chapter?.detail?.item ?: detail?.item ?: return null
    return item.chapterTarget(chapter?.mediaId ?: mediaId, chapter?.url ?: item.extra["chapterUrl"].orEmpty())
}

internal fun isMatchingSerialChapter(
    chapter: MediaItem,
    currentChapterId: String,
    currentChapterUrl: String,
    hints: List<String>,
): Boolean = checkNotNull(RustParsers.request(89, {
    text("MATCH_SERIAL_CHAPTER")
    text(chapter.id)
    text(chapter.url)
    text(currentChapterId)
    text(currentChapterUrl)
    strings(hints)
}) { flag() }) { "Rust serial chapter match (op 89) unavailable" }

/**
 * Optional read-state bundle consumed by the shared chapter picker.
 *
 * The reader's chapter sheet leaves every field at its default, so it keeps rendering exactly as
 * before; only serial gallery detail supplies per-chapter history and a next-unread target.
 */
data class ChapterPickerReadState(
    val progressByMediaId: Map<String, ReadingProgress> = emptyMap(),
    val nextUnreadChapter: MediaItem? = null,
    val nextUnreadBoundaryLabel: String? = null,
    /** Media ids with a `COMPLETED` download row; powers the 已下载 filter and badge. */
    val downloadedMediaIds: Set<String> = emptySet(),
) {
    fun progressLabel(chapterId: String): String? = chapterProgressLabel(progressByMediaId[chapterId])

    fun isCompleted(chapterId: String): Boolean =
        progressByMediaId[chapterId]?.completed == true

    fun isDownloaded(chapterId: String): Boolean = chapterId in downloadedMediaIds
}

/** 全部 / 未读 / 已读 / 已下载 filters for the chapter picker chips. */
enum class ChapterFilter(val label: String) {
    ALL("全部"),
    UNREAD("未读"),
    READ("已读"),
    DOWNLOADED("已下载"),
}

internal fun filterChapters(
    chapters: List<MediaItem>,
    filter: ChapterFilter,
    readState: ChapterPickerReadState,
): List<MediaItem> = when (filter) {
    ChapterFilter.ALL -> chapters
    ChapterFilter.UNREAD -> chapters.filterNot { readState.isCompleted(it.id) }
    ChapterFilter.READ -> chapters.filter { readState.isCompleted(it.id) }
    ChapterFilter.DOWNLOADED -> chapters.filter { readState.isDownloaded(it.id) }
}

/** "已读" / "读到 N 页" marker for a chapter tile; untouched chapters get no marker. */
internal fun chapterProgressLabel(progress: ReadingProgress?): String? = when {
    progress == null -> null
    progress.completed -> "已读"
    progress.currentPage > 0 -> "读到 ${progress.currentPage} 页"
    else -> null
}

/** Stable per-site chapter hints a catalogue entry may carry (id / uuid / hid). */
internal fun serialChapterHints(chapter: MediaItem): List<String> = listOfNotNull(
    chapter.extra["chapterId"],
    chapter.extra["chapterUuid"],
    chapter.extra["chapterHid"],
)

/**
 * Baozimh addresses chapters by a work-scoped slot (`0_1`), so a slot hint is only proof together
 * with its work id: a bare suffix match would pair `0_1` with any work that happens to use it.
 */
internal fun isMatchingChapterSlot(chapter: MediaItem, workId: String?, slot: String?): Boolean {
    val work = workId?.takeIf { it.isNotBlank() } ?: return false
    val value = slot?.takeIf { it.isNotBlank() } ?: return false
    if (chapter.id == "$work:$value") return true
    // The extra is only proof together with its own work id: another work may use the same slot.
    return chapter.extra["comicId"] == work && chapter.extra["chapterSlot"] == value
}

/** A work page can describe a chapter without using its id. Never infer one from list order. */
internal fun List<MediaItem>.boundSerialChapter(item: MediaItem, workId: String?, mediaId: String = item.id): MediaItem? {
    if (!item.kind.isSerialComic || workId.isNullOrBlank() || isEmpty()) return null
    val hints = serialChapterHints(item)
    val chapterUrl = item.extra["chapterUrl"].orEmpty()
    return singleOrNull { chapter ->
        val owner = chapter.extra["comicId"] ?: chapter.extra["seriesId"]
        val sameWork = (owner.isNullOrBlank() || owner == workId) &&
            (':' !in chapter.id || chapter.id.startsWith("$workId:"))
        chapter.siteId == item.siteId && chapter.kind.isSerialComic && sameWork &&
            chapter.id.isNotBlank() && chapter.id != workId && chapter.url.isNotBlank() &&
            if (mediaId != workId) chapter.id == mediaId
            else isMatchingSerialChapter(chapter, mediaId, chapterUrl, hints) ||
                isMatchingChapterSlot(chapter, workId, item.extra["chapterSlot"])
    }
}

/**
 * First chapter strictly after [currentChapter] whose history is absent or unfinished.
 * Chapters before the current one are never suggested; a missing current match scans from the
 * beginning so an unrecognised entry still gets a useful target. Null means the boundary was hit.
 */
internal fun findNextUnreadChapter(
    chapters: List<MediaItem>,
    currentChapter: MediaItem,
    progressByMediaId: Map<String, ReadingProgress>,
): MediaItem? {
    val index = checkNotNull(RustParsers.request(89, {
        text("NEXT_UNREAD_CHAPTER")
        text(currentChapter.id)
        text(currentChapter.extra["chapterUrl"].orEmpty())
        strings(serialChapterHints(currentChapter))
        int(chapters.size)
        chapters.forEach { chapter ->
            text(chapter.id)
            text(chapter.url)
            flag(progressByMediaId[chapter.id]?.completed == true)
        }
    }) {
        val idx = int()
        require(if (chapters.isEmpty()) idx == -1 else idx in -1 until chapters.size)
        idx
    }) { "Rust next unread chapter (op 89) unavailable" }
    return index.takeIf { it >= 0 }?.let(chapters::get)
}
