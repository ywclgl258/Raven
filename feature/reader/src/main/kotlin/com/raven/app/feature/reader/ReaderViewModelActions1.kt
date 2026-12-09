package com.raven.app.feature.reader

import com.raven.app.core.model.MediaItem

/**
 * ReaderViewModel actions as same-package extensions; call sites are unchanged.
 */

internal suspend fun ReaderViewModel.handleCommand(id: Long, action: suspend (ReaderEvent) -> Unit) = session.commands.handle(id, action)

internal suspend fun ReaderViewModel.openQueuedItem(event: ReaderEvent.OpenNextQueueItem, open: suspend () -> Boolean) = queue.open(event, open)

internal fun ReaderViewModel.protectOpenDownloads(): () -> Unit = session.protectOpenDownloads(activeReaderSessions)

internal fun ReaderViewModel.loadGallery(forceRefresh: Boolean = false) = controllers.loadGallery(forceRefresh)

internal fun ReaderViewModel.onStripViewportProgress(
        anchorChapterId: String,
        anchorPage: Int,
        visiblePagesByChapter: Map<String, Set<Int>>,
        scrollOffsetPx: Int,
        remainingItemsToBottom: Int,
        request: StripScrollRequest? = stripScrollRequests.value,
    ) {
        if (!session.acceptStripProgress(request)) return
        chapters.onStripViewportProgress(anchorChapterId, anchorPage, visiblePagesByChapter, scrollOffsetPx, remainingItemsToBottom)
    }

internal fun ReaderViewModel.retryAppendedChapterPage(chapterMediaId: String, pageNumber: Int) = chapters.retryAppendedChapterPage(chapterMediaId, pageNumber)

internal fun ReaderViewModel.openPreviousChapter() = chapters.openPreviousChapter()

internal fun ReaderViewModel.openNextChapter() = chapters.openNextChapter()

internal fun ReaderViewModel.openChapter(chapter: MediaItem) = chapters.openChapter(chapter)

internal fun ReaderViewModel.preloadNextSerialChapterIfNeeded(forceRetry: Boolean = false) = chapters.preloadNextSerialChapterIfNeeded(forceRetry)

internal fun ReaderViewModel.retryAppendNextChapter() = preloadNextSerialChapterIfNeeded(forceRetry = true)

internal fun ReaderViewModel.onStripChapterPullReleased() = chapters.onStripChapterPullReleased()

internal fun ReaderViewModel.refreshChapters() = chapters.refreshChapters()

internal fun ReaderViewModel.onChapterNavigationFailed() = chapters.onChapterNavigationFailed()

internal fun ReaderViewModel.onScreenStarted() {
        if (pendingCommands.value.none { it.event is ReaderEvent.OpenChapter }) chapters.onScreenStarted()
    }

internal fun ReaderViewModel.onViewportOrientationChanged(isLandscape: Boolean) = viewport.onViewportOrientationChanged(isLandscape)

internal fun ReaderViewModel.onViewportSizeChanged(widthPx: Int, heightPx: Int) = viewport.onViewportSizeChanged(widthPx, heightPx)

internal fun ReaderViewModel.onVisiblePagesChanged(anchorPage: Int, visiblePages: Set<Int> = setOf(anchorPage), scrollOffsetPx: Int = 0) =
        viewport.onVisiblePagesChanged(anchorPage, visiblePages, scrollOffsetPx)

internal fun ReaderViewModel.onLogicalPageChanged(page: Int, half: WidePageHalf) = viewport.onLogicalPageChanged(page, half)

internal fun ReaderViewModel.jumpToLogicalPage(page: Int, half: WidePageHalf) = viewport.jumpToLogicalPage(page, half)

internal fun ReaderViewModel.jumpToPage(page: Int, scrollOffsetPx: Int = 0, closeOverlays: Boolean = false, chapterId: String = session.mediaId) =
        viewport.jumpToPage(page, scrollOffsetPx, closeOverlays, chapterId)

internal fun ReaderViewModel.retryPage(pageNumber: Int) = viewport.retryPage(pageNumber)

internal fun ReaderViewModel.onSpreadSheetChanged(sheet: List<Int>) = viewport.onSpreadSheetChanged(sheet)

internal fun ReaderViewModel.onStripEndReached() = controllers.navigation.onStripEndReached { setSmoothStripScroll(enabled = false) }

internal fun ReaderViewModel.navigateAdjacentPage(forward: Boolean): Boolean = controllers.navigation.navigateAdjacentPage(forward)

internal fun ReaderViewModel.handleVolumeKey(up: Boolean, isLongPress: Boolean): Boolean = controllers.navigation.handleVolumeKey(up, isLongPress)

internal fun ReaderViewModel.onInteractionStateChanged(isZoomedOrDragging: Boolean) = presentation.onInteractionStateChanged(isZoomedOrDragging)

internal fun ReaderViewModel.previewScrubPage(pageNumber: Int) = presentation.previewScrubPage(pageNumber)

internal fun ReaderViewModel.endScrubPreview() = presentation.endScrubPreview()

internal fun ReaderViewModel.toggleChrome() = presentation.toggleChrome()
