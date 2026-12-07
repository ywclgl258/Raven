package com.raven.app.feature.reader

import android.graphics.Bitmap
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.media.reader.ReaderBufferState
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId

/** 阅读器 UI 状态契约：连续条漫章节、含全部派生属性的 `ReaderUiState` 与一次性 `ReaderEvent`。从 `ReaderViewModel.kt` 拆出，包名与语义不变。 */

enum class SlideshowOrder {
    SEQUENTIAL,
    RANDOM,
}

/**
 * Seamlessly appended serial chapter rendered below the primary chapter in continuous STRIP mode.
 */
data class SerialStripChapter(
    val mediaId: String,
    val title: String,
    val url: String,
    val detail: GalleryDetail,
    val sourceRoot: String,
    val pageNumbers: List<Int>,
    val bufferState: ReaderBufferState<LoadedReaderPage> = ReaderBufferState(),
    val pageAspectRatios: Map<Int, Float> = emptyMap(),
    val preparedPageLinks: Map<Int, GalleryPage> = emptyMap(),
    val preparedPreferOriginal: Boolean = false,
)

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
            )
        }

    val displayTitle: String
        get() = if (preferences.mode == ReaderMode.STRIP && !activeStripChapterTitle.isNullOrBlank()) {
            activeStripChapterTitle
        } else {
            detail?.item?.title ?: siteDisplayName
        }

    val displayCurrentPage: Int
        get() = if (preferences.mode == ReaderMode.STRIP && activeStripChapterPage != null) {
            activeStripChapterPage
        } else {
            currentPage
        }

    val displayTotalPages: Int
        get() = if (preferences.mode == ReaderMode.STRIP && activeStripChapterTotalPages != null) {
            activeStripChapterTotalPages
        } else {
            totalPages
        }

    val effectiveSpread: Int
        get() = if (preferences.mode == ReaderMode.SPREAD && isLandscapeViewport) 2 else 1

    internal val spreadNavigator: ReaderSpreadLayout?
        get() = buildSpreadLayout()

    val currentSheetPages: List<Int>
        get() = spreadNavigator?.sheetFor(currentPage) ?: listOf(currentPage)

    val activeStripChapter: SerialStripChapter?
        get() = if (preferences.mode == ReaderMode.STRIP && activeStripChapterId != null) {
            appendedChapters.firstOrNull { it.mediaId == activeStripChapterId }
        } else {
            null
        }

    val activeDetail: GalleryDetail?
        get() = activeStripChapter?.detail ?: detail

    val activeUrl: String
        get() = activeStripChapter?.url?.takeIf(String::isNotBlank)
            ?: detail?.item?.url?.takeIf(String::isNotBlank)
            ?: url

    val activePageNumbers: List<Int>
        get() = activeStripChapter?.pageNumbers ?: pageNumbers

    val activeBufferState: ReaderBufferState<LoadedReaderPage>
        get() = activeStripChapter?.bufferState ?: bufferState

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

    val effectivePreviousChapter: MediaItem?
        get() {
            val idx = activeChapterIndex
            return if (idx >= 0) {
                chapters.getOrNull(idx - 1)?.takeIf { it.url.isNotBlank() }
            } else {
                previousChapter
            }
        }

    val effectiveNextChapter: MediaItem?
        get() {
            val idx = activeChapterIndex
            return if (idx >= 0) {
                chapters.getOrNull(idx + 1)?.takeIf { it.url.isNotBlank() }
            } else {
                nextChapter
            }
        }

    val tapZoneConfig: TapZoneConfig
        get() = TapZoneConfig.parse(preferences.tapZonePreset, tapZonesEnabled)

    val logicalPages: List<LogicalReaderPage>
        get() = buildLogicalPages(
            pageNumbers = pageNumbers,
            pageAspectRatios = pageAspectRatios,
            autoSplitWidePages = autoSplitWidePages &&
                (preferences.mode == ReaderMode.LTR || preferences.mode == ReaderMode.RTL),
        )

    val displayMediaId: String
        get() = if (preferences.mode == ReaderMode.STRIP) activeStripChapterId ?: mediaId else mediaId

    val isCurrentPageBookmarked: Boolean
        get() = pageBookmarks.any { it.mediaId == displayMediaId && it.page == displayCurrentPage }

    val isCurrentPageImageFavorited: Boolean
        get() = displayCurrentPage in imageFavoritePages

    val isCurrentPageRenderReady: Boolean
        get() {
            val active = activeStripChapter
            if (active != null) {
                if (active.pageNumbers.isEmpty()) return false
                val targetPage = activeStripChapterPage ?: active.pageNumbers.first()
                return targetPage in active.bufferState.pages && targetPage !in active.bufferState.errors
            }
            if (pageNumbers.isEmpty()) return false
            val targetPages = if (preferences.mode == ReaderMode.SPREAD) currentSheetPages else listOf(currentPage)
            return targetPages.all { p -> p in bufferState.pages && p !in bufferState.errors }
        }

    val progressPercent: Int
        get() = if (displayTotalPages <= 0) 0 else (displayCurrentPage * 100L / displayTotalPages).coerceIn(0L, 100L).toInt()

    /** Effective window brightness (`-1f` = follow system, `0f..1f` = explicit override). */
    val effectiveBrightnessFloat: Float
        get() = if (preferences.brightnessPercent < 0) {
            -1f
        } else {
            (preferences.brightnessPercent.coerceIn(0, 100) / 100f).coerceIn(0.01f, 1f)
        }
}

/**
 * One-shot side effects emitted by [ReaderViewModel] for programmatic scrolls, SAF export,
 * image sharing, sequential queue transitions, and serial chapter advancement.
 */
sealed interface ReaderEvent {
    data class ScrollToPage(
        val page: Int,
        val scrollOffsetPx: Int = 0,
        val chapterId: String? = null,
        val wideHalf: WidePageHalf = WidePageHalf.FULL,
    ) : ReaderEvent

    data class RequestSaveDocument(
        val prepared: PreparedExport,
        val suggestedFileName: String,
        val mimeType: String,
    ) : ReaderEvent

    data class RequestOpenDocumentTree(
        val prepared: PreparedExport,
    ) : ReaderEvent

    data class RequestShareExport(
        val prepared: PreparedExport,
        val subject: String,
    ) : ReaderEvent

    data class OpenNextQueueItem(
        val previous: PlaybackQueueSession,
        val replacement: PlaybackQueueSession,
        val nextItem: MediaItem,
    ) : ReaderEvent

    data class OpenChapter(
        val nextItem: MediaItem,
        val parent: RavenRoute.ReaderParent? = null,
    ) : ReaderEvent
}

internal fun ReaderEvent.preparedExport(): PreparedExport? = when (this) {
    is ReaderEvent.RequestSaveDocument -> prepared
    is ReaderEvent.RequestOpenDocumentTree -> prepared
    is ReaderEvent.RequestShareExport -> prepared
    else -> null
}
