package com.raven.app.feature.reader

import android.graphics.Bitmap
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.media.reader.ReaderBufferState
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import com.raven.app.core.media.download.PlaybackQueueSession

/** 阅读器 UI 状态契约：连续条漫章节、含全部派生属性的 `ReaderUiState` 与一次性 `ReaderEvent`。从 `ReaderViewModel.kt` 拆出，包名与语义不变。 */

/**
 * Immutable UI state for [ReaderScreen].
 */
data class ReaderUiState(
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val offlineOnly: Boolean,
    val siteDisplayName: String = siteId.value,
    val supportsOriginalImages: Boolean = false,
    val supportsChallengeVerification: Boolean = false,
    val isLoading: Boolean = true,
    val detail: GalleryDetail? = null,
    val pageNumbers: List<Int> = emptyList(),
    val totalPages: Int = 0,
    val sourceRoot: String = "",
    val currentPage: Int = 1,
    val stripScrollOffsetPx: Int = 0,
    val pendingStripRestoreOffsetPx: Int? = null,
    val bufferState: ReaderBufferState<LoadedReaderPage> = ReaderBufferState(),
    val pageAspectRatios: Map<Int, Float> = emptyMap(),
    val pageTrims: Map<String, Map<Int, ReaderPageTrim>> = emptyMap(),
    val appendedChapters: List<SerialStripChapter> = emptyList(),
    val isAppendingNextChapter: Boolean = false,
    val appendNextChapterError: String? = null,
    val hasReachedFinalSerialChapter: Boolean = false,
    val activeStripChapterId: String? = null,
    val activeStripChapterTitle: String? = null,
    val activeStripChapterPage: Int? = null,
    val activeStripChapterOffsetPx: Int = 0,
    val activeStripChapterTotalPages: Int? = null,
    val showReaderTutorial: Boolean = false,
    val preferences: ReaderPreferences = ReaderPreferences(),
    val isPerBookOverride: Boolean = false,
    val isLandscapeViewport: Boolean = false,
    val chromeVisible: Boolean = true,
    val showStatusBar: Boolean = false,
    val tapZonesEnabled: Boolean = true,
    val autoSplitWidePages: Boolean = false,
    /** Session-only override for `SPREAD` facing-page direction; `null` follows the book language. */
    val spreadRtlOverride: Boolean? = null,
    val imageUpscaleMode: ImageUpscaleMode = ImageUpscaleMode.OFF,
    val currentWidePageHalf: WidePageHalf = WidePageHalf.FULL,
    val autoWebtoonUndoFromMode: ReaderMode? = null,
    val offscreenMemoryBudgetMb: Int = (ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES / (1024L * 1024L)).toInt(),
    val recommendedMemoryBudgetMb: Int = (ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES / (1024L * 1024L)).toInt(),
    val activeSheet: ReaderSheet = ReaderSheet.NONE,
    val activeQuickPanel: ReaderQuickPanel = ReaderQuickPanel.NONE,
    val autoPageIntervalSeconds: Int = 0,
    val smoothStripScroll: Boolean = false,
    val resumeStripScrollAfterTouch: Boolean = false,
    val slideshowOrder: SlideshowOrder = SlideshowOrder.SEQUENTIAL,
    val pageBookmarks: List<PageBookmark> = emptyList(), val imageFavoritePages: Set<Int> = emptySet(),
    val thumbnailPageBookmarks: List<PageBookmark> = emptyList(), val queueSession: PlaybackQueueSession? = null,
    val showQueueNextCard: Boolean = false,
    val previousChapter: MediaItem? = null,
    val nextChapter: MediaItem? = null,
    val chapters: List<MediaItem> = emptyList(),
    val readingProgressByMediaId: Map<String, com.raven.app.core.model.ReadingProgress> = emptyMap(),
    /** Completed offline download media ids for this site; drives chapter badges/filter. */
    val downloadedChapterIds: Set<String> = emptySet(),
    val isChapterListReady: Boolean = false,
    val isChapterListLoading: Boolean = false,
    val chapterListError: String? = null,
    val isChapterTransitionLoading: Boolean = false,
    val isExporting: Boolean = false,
    val exportStatusText: String? = null,
    val authRequired: Boolean = false,
    val authMessage: String? = null,
    val challengeRequired: Boolean = false,
    val errorMessage: String? = null,
    val snackbarMessage: String? = null,
) {
    internal fun pageTrim(chapterId: String, pageNumber: Int, bitmap: Bitmap?): NormalizedCropRect {
        if (!preferences.autoTrimMargins) return NormalizedCropRect.NONE
        val trim = pageTrims[chapterId]?.get(pageNumber) ?: return NormalizedCropRect.NONE
        return if (bitmap == null || trim.matches(bitmap)) trim.rect else NormalizedCropRect.NONE
    }

    val isSerialComic: Boolean
        get() = !offlineOnly && detail?.let {
            it.item.kind == MediaKind.SERIAL_COMIC || !it.chaptersUrl.isNullOrBlank()
        } == true

    internal val stripTailChapterIndex: Int
        get() {
            val tail = appendedChapters.lastOrNull()
            val item = tail?.detail?.item ?: detail?.item ?: return -1
            val chapterId = tail?.mediaId ?: mediaId
            val chapterUrl = tail?.url ?: item.extra["chapterUrl"].orEmpty()
            val hints = listOfNotNull(item.id, item.extra["chapterId"], item.extra["chapterUuid"], item.extra["chapterHid"])
            return chapters.indexOfFirst { isMatchingSerialChapter(it, chapterId, chapterUrl, hints) }
        }

    internal val nextStripChapter: MediaItem?
        get() = if (appendedChapters.isEmpty()) {
            nextChapter
        } else {
            val index = stripTailChapterIndex
            if (index < 0) null else chapters.getOrNull(index + 1)?.takeIf { it.url.isNotBlank() }
        }

    /** Read markers and the next-unread target for the reader's chapter sheet (mirrors gallery detail). */
    internal val chapterPickerReadState: ChapterPickerReadState
        get() {
            val current = detail?.item ?: chapters.firstOrNull { it.id == mediaId }
                ?: return ChapterPickerReadState(progressByMediaId = readingProgressByMediaId)
            val next = findNextUnreadChapter(chapters, current, readingProgressByMediaId)
            val allDone = chapters.isNotEmpty() && chapters.all { readingProgressByMediaId[it.id]?.completed == true }
            val boundary = when {
                next != null || chapters.isEmpty() -> null
                allDone -> "全部章节已读完"
                else -> "后续章节已读完"
            }
            return ChapterPickerReadState(
                progressByMediaId = readingProgressByMediaId,
                nextUnreadChapter = next,
                nextUnreadBoundaryLabel = boundary,
                downloadedMediaIds = downloadedChapterIds,
            )
        }

    internal val albumBlockSize: Int?
        get() = detail?.item?.extra?.get("albumBlockSize")?.toIntOrNull()?.takeIf { !offlineOnly && it in 1 until totalPages }

    internal val albumBlockStatus: String?
        get() {
            val size = albumBlockSize ?: return null
            if (currentPage in bufferState.errors) return "当前图片加载失败"
            val next = ((currentPage - 1) / size + 1) * size + 1
            if (next > totalPages) return "最后一批"
            val batch = next..minOf(next + size - 1, totalPages)
            if (bufferState.errors.keys.any { it in batch }) return "下一批加载失败"
            return when {
                bufferState.pages.keys.any { it in batch } -> "下一批可读"
                bufferState.loadingPages.any { it in batch } -> "下一批加载中"
                else -> "下一批按需加载"
            }
        }

    internal val activeChapterIndex: Int
        get() {
            if (chapters.isEmpty()) return -1
            val active = activeStripChapter
            val item = active?.detail?.item ?: detail?.item ?: return -1
            val chapterId = active?.mediaId ?: mediaId
            val chapterUrl = active?.url ?: item.extra["chapterUrl"].orEmpty()
            val hints = listOfNotNull(item.id, item.extra["chapterId"], item.extra["chapterUuid"], item.extra["chapterHid"])
            return chapters.indexOfFirst { isMatchingSerialChapter(it, chapterId, chapterUrl, hints) }
        }
}
