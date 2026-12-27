package com.raven.app.feature.reader

import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.provenChapterId
import com.raven.app.core.model.toResumeRecord
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

/** 图集详情 UI 状态契约：下载 Sheet、标签操作、续读目标、`GalleryDetailUiState` 与 `GalleryDetailEvent`。从 `GalleryDetailViewModel.kt` 拆出。 */

data class DownloadSheetState(
    val visible: Boolean = false,
    val downloadAll: Boolean = true,
    val rangeInput: String = "",
    val parsedPages: List<Int> = emptyList(),
    val validationError: String? = null,
    val isSubmitting: Boolean = false,
    val preferOriginal: Boolean? = null,
    val qualityLocked: Boolean = false,
    val submitError: String? = null,
)

/**
 * Target tag inspected via long-press inside [GalleryDetailScreen].
 */
data class TagActionState(
    val tag: TagRef,
    val translatedLabel: String,
    val isFavorited: Boolean,
    val isSubscribed: Boolean,
)

/** Concrete resume destination: which chapter to open, at which page. */
data class GalleryResumeTarget(
    val item: MediaItem,
    val startPage: Int,
    val completed: Boolean,
    /** True when the target chapter differs from the page currently on screen. */
    val isOtherChapter: Boolean,
)

/**
 * Immutable UI state for [GalleryDetailScreen].
 */
data class GalleryDetailUiState(
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val siteDescriptor: SiteDescriptor? = null,
    val siteDisplayName: String = siteId.value,
    val isLocal: Boolean = siteId.isLocal,
    val isLoading: Boolean = true,
    val offlineCopyDeleted: Boolean = false,
    val detail: GalleryDetail? = null,
    val downloadedPages: List<Int> = emptyList(),
    val isOfflineComplete: Boolean = false,
    val sourceRoot: String = "",
    val localSizeLabel: String? = null,
    val readingProgress: ReadingProgress? = null,
    /** Reactive site-wide reading history keyed by media/chapter id (one row per work). */
    val readingProgressByMediaId: Map<String, ReadingProgress> = emptyMap(),
    /** Work-level id for serial comics (`comicId`); null for one-shot works. */
    val workSeriesId: String? = null,
    val isFavorite: Boolean = false,
    val isLiked: Boolean = false,
    val isInWatchLater: Boolean = false,
    val showDetailTutorial: Boolean = false,
    val shelves: List<ShelfWithSummary> = emptyList(),
    val containingShelfIds: Set<String> = emptySet(),
    val showShelfPicker: Boolean = false,
    val pageBookmarks: List<PageBookmark> = emptyList(),
    val activeDownload: DownloadItem? = null,
    val translateTags: Boolean = true,
    val tagDictionaryRevision: Long = 0L,
    val relatedItems: List<MediaItem> = emptyList(),
    val chapters: List<MediaItem> = emptyList(),
    /** Media ids with a completed offline download row for this site; drives chapter badges. */
    val downloadedChapterIds: Set<String> = emptySet(),
    val chaptersLoading: Boolean = false,
    val chaptersError: String? = null,
    val favoritedTagSlugs: Set<String> = emptySet(),
    val subscribedTagSlugs: Set<String> = emptySet(),
    val isSeriesFollowed: Boolean = false,
    val seriesFollowSupported: Boolean = false,
    val seriesFollowInProgress: Boolean = false,
    val downloadSheet: DownloadSheetState = DownloadSheetState(),
    val tagAction: TagActionState? = null,
    /** Author inspected via long-press; shown in the author action sheet. */
    val authorAction: AuthorRef? = null,
    val isExporting: Boolean = false,
    val exportStatusText: String? = null,
    val authRequired: Boolean = false,
    val authMessage: String? = null,
    val challengeRequired: Boolean = false,
    val errorMessage: String? = null,
    val snackbarMessage: String? = null,
    val snackbarEventId: Long = 0L,
    val offlineOnly: Boolean = false,
    val readerMode: ReaderMode? = null,
    val placeholderTitle: String = "",
    val placeholderCoverUrl: String = "",
) {
    val placeholderItem: MediaItem?
        get() = if (placeholderTitle.isBlank() && placeholderCoverUrl.isBlank()) {
            null
        } else {
            MediaItem(
                siteId = siteId,
                id = mediaId,
                url = url,
                kind = siteDescriptor?.primaryKind ?: MediaKind.COMIC,
                title = placeholderTitle,
                coverUrl = placeholderCoverUrl,
            )
        }
    val supportsOriginalDownloads: Boolean
        get() = siteDescriptor?.hasCapability(SiteCapability.ORIGINAL_IMAGES) == true

    val hasResumeProgress: Boolean
        get() = resumeTarget?.completed == false

    /**
     * Where "继续阅读" must land. Inside one serial work the reader can hop chapters, so the newest
     * position of the whole work wins — resuming the chapter this page belongs to would rewind to
     * wherever that chapter was left before the jump.
     */
    val resumeTarget: GalleryResumeTarget?
        get() {
            val currentDetail = detail ?: return null
            val latest = workResumeProgress ?: return null
            if (offlineOnly || serialWorkId == null) {
                val progress = latest
                val total = (currentDetail.pageCount.takeIf { it > 0 } ?: progress.totalPages).coerceAtLeast(1)
                if (progress.currentPage <= 0) return null
                return GalleryResumeTarget(
                    item = currentDetail.item,
                    startPage = if (progress.completed) 1 else progress.currentPage.coerceIn(1, total),
                    completed = progress.completed,
                    isOtherChapter = false,
                )
            }
            if (!latest.completed && latest.currentPage > 0) {
                val item = chapterItemFor(latest, currentDetail)
                val total = latest.totalPages.coerceAtLeast(latest.currentPage).coerceAtLeast(1)
                return GalleryResumeTarget(
                    item = item,
                    startPage = latest.currentPage.coerceIn(1, total),
                    completed = false,
                    isOtherChapter = item.id != currentDetail.item.id,
                )
            }
            nextUnreadChapter?.let { chapter ->
                return GalleryResumeTarget(
                    item = chapter,
                    startPage = chapterResumePage(chapter) ?: RavenRoute.Reader.FIRST_PAGE,
                    completed = false,
                    isOtherChapter = chapter.id != currentDetail.item.id,
                )
            }
            val item = chapterItemFor(latest, currentDetail)
            return GalleryResumeTarget(
                item = item,
                startPage = 1,
                completed = true,
                isOtherChapter = item.id != currentDetail.item.id,
            )
        }

    private val serialWorkId: String?
        get() = workSeriesId?.takeIf { it.isNotBlank() && detail?.item?.kind?.isSerialComic == true }

    private val displayedMediaId: String
        get() = detail?.item?.id?.takeIf(String::isNotBlank) ?: mediaId

    private val requiresChapterMatch: Boolean
        get() = detail?.item?.extra?.get("requireChapterMatch") == "true"

    private val ownProgress: ReadingProgress?
        get() {
            val id = displayedMediaId
            return (readingProgressByMediaId[id] ?: readingProgress)?.takeIf { it.siteId == siteId && it.mediaId == id }
        }

    /** A bare work row cannot identify the chapter displayed by a later catalogue. */
    val resumeNeedsChapterPick: Boolean
        get() = !offlineOnly && serialWorkId == displayedMediaId && !detail?.chaptersUrl.isNullOrBlank() &&
            chapters.size != 1 && (ownProgress != null || requiresChapterMatch && latestChapter != null) && workResumeProgress == null

    val offlineOpenPage: Int
        get() {
            if (serialWorkId == displayedMediaId) return RavenRoute.Reader.FIRST_PAGE
            val own = ownProgress ?: return RavenRoute.Reader.UNSPECIFIED_START_PAGE
            return own.currentPage.takeIf { !own.completed && it > 0 } ?: RavenRoute.Reader.FIRST_PAGE
        }

    /** A download can only open its own media key. Online, prefer a known chapter over a newer root. */
    val workResumeProgress: ReadingProgress?
        get() {
            if (serialWorkId == null) return ownProgress
            if (offlineOnly) return ownProgress?.takeIf { it.toResumeRecord().provenChapterId() != null }
            val latest = latestChapter ?: return null
            if (!requiresChapterMatch) return latest
            val chapter = chapters.singleOrNull { it.siteId == siteId && it.id == latest.mediaId } ?: return null
            return latest.copy(url = chapter.url)
        }

    private val latestChapter: ReadingProgress?
        get() = serialWorkId?.let { work ->
            (readingProgressByMediaId.values.asSequence() + sequenceOf(readingProgress).filterNotNull())
                .latestSerialChapter(siteId, work)
        }

    internal fun chapterResumePage(chapter: MediaItem): Int? = readingProgressByMediaId[chapter.id]
        ?.takeIf { it.siteId == chapter.siteId && !it.completed && it.currentPage > 0 }?.currentPage

    val resumeStartPage: Int
        get() = resumeTarget?.startPage ?: offlineOpenPage

    val primaryCtaLabel: String
        get() {
            val target = resumeTarget ?: return if (resumeNeedsChapterPick) "选择章节继续" else "开始阅读"
            if (target.completed) return "重新阅读"
            if (target.startPage > 1) return "继续阅读 (第 ${target.startPage} 页)"
            return if (target.isOtherChapter) "继续阅读" else "开始阅读"
        }

    private fun chapterItemFor(progress: ReadingProgress, currentDetail: GalleryDetail): MediaItem =
        if (progress.mediaId == currentDetail.item.id) {
            currentDetail.item
        } else {
            MediaItem(
                siteId = progress.siteId,
                id = progress.mediaId,
                url = progress.url,
                kind = progress.kind,
                title = progress.title,
                coverUrl = progress.coverUrl,
                pageCount = progress.totalPages.takeIf { it > 0 },
            )
        }

    val completedDownload: DownloadItem?
        get() = activeDownload?.takeIf {
            !isLocal && it.kind.isGallery && it.status == DownloadStatus.COMPLETED &&
                it.siteId == siteId && it.mediaId == detail?.item?.id
        }

    val canOpenOffline: Boolean
        get() = isLocal || isOfflineComplete || downloadedPages.isNotEmpty() ||
            activeDownload?.status == DownloadStatus.COMPLETED

    /** First unread/unfinished chapter after the current one, or null at the list boundary. */
    val nextUnreadChapter: MediaItem?
        get() {
            val current = detail ?: return null
            return findNextUnreadChapter(
                chapters = chapters,
                currentChapter = current.item,
                progressByMediaId = readingProgressByMediaId,
            )
        }

    val allChaptersCompleted: Boolean
        get() = chapters.isNotEmpty() && chapters.all { chapter ->
            readingProgressByMediaId[chapter.id]?.completed == true
        }

    /** Boundary copy shown when "下一未读" is disabled. */
    val nextUnreadBoundaryLabel: String?
        get() = when {
            chapters.isEmpty() || nextUnreadChapter != null -> null
            allChaptersCompleted -> "全部章节已读完"
            else -> "后续章节已读完"
        }

    val chapterPickerReadState: ChapterPickerReadState
        get() = ChapterPickerReadState(
            progressByMediaId = readingProgressByMediaId,
            nextUnreadChapter = nextUnreadChapter,
            nextUnreadBoundaryLabel = nextUnreadBoundaryLabel,
            downloadedMediaIds = downloadedChapterIds,
        )
}

/**
 * One-shot side effects emitted by [GalleryDetailViewModel] for SAF export pickers.
 */
sealed interface GalleryDetailEvent {
    data class RequestSaveDocument(
        val prepared: PreparedExport,
        val suggestedFileName: String,
        val mimeType: String,
    ) : GalleryDetailEvent
}
