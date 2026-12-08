package com.raven.app.feature.reader

import com.raven.app.core.model.ReaderMode

internal class ReaderViewportController(
    private val session: ReaderSession,
    private val pageBuffer: ReaderPageBufferController,
    private val progressStore: ReaderProgressStore,
    private val queue: ReaderQueueController,
    private val chapters: ReaderSerialChapterController,
    private val onPageRead: () -> Unit = {},
) {
    fun onViewportSizeChanged(widthPx: Int, heightPx: Int) {
        val pixels = widthPx.toLong() * heightPx.toLong()
        session.viewportDecodeBudget = if (pixels <= 0L) {
            0L
        } else {
            (pixels * VIEWPORT_ZOOM_FACTOR).coerceAtMost(MAX_VIEWPORT_DECODE_PIXELS)
        }
    }

    fun onViewportOrientationChanged(isLandscape: Boolean) {
        if (session.state.isLandscapeViewport == isLandscape) return
        session.update { it.copy(isLandscapeViewport = isLandscape) }
        val state = session.state
        if (state.pageNumbers.isNotEmpty()) {
            pageBuffer.current()?.updateWindow(page = state.currentPage, visible = state.currentSheetPages.toSet())
        }
    }

    fun onVisiblePagesChanged(anchorPage: Int, visiblePages: Set<Int>, scrollOffsetPx: Int) {
        val state = session.state
        if (state.pageNumbers.isEmpty()) return
        val safeAnchor = nearestPageIn(state.pageNumbers, anchorPage)
        val safeVisible = visiblePages.filter { it in state.pageNumbers }.toSet().ifEmpty { setOf(safeAnchor) }
        val safeOffset = scrollOffsetPx.coerceAtLeast(0)

        val pageChanged = safeAnchor != state.currentPage
        val offsetChanged = state.preferences.mode == ReaderMode.STRIP && safeOffset != state.stripScrollOffsetPx
        if (pageChanged || offsetChanged) {
            if (pageChanged) onPageRead()
            session.update {
                it.copy(
                    currentPage = safeAnchor,
                    stripScrollOffsetPx = if (it.preferences.mode == ReaderMode.STRIP) safeOffset else it.stripScrollOffsetPx,
                )
            }
            progressStore.schedule(page = safeAnchor, scrollOffsetPx = safeOffset)
            queue.onPageChanged(safeAnchor)
        }
        pageBuffer.current()?.updateWindow(page = safeAnchor, visible = safeVisible)
    }

    fun onLogicalPageChanged(page: Int, half: WidePageHalf) {
        if (session.state.currentWidePageHalf != half) session.update { it.copy(currentWidePageHalf = half) }
        onVisiblePagesChanged(anchorPage = page, visiblePages = setOf(page), scrollOffsetPx = 0)
    }

    fun jumpToLogicalPage(page: Int, half: WidePageHalf) {
        val state = session.state
        if (state.pageNumbers.isEmpty()) return
        progressStore.clearPending()
        val target = nearestPageIn(state.pageNumbers, page)
        session.update { it.copy(currentPage = target, currentWidePageHalf = half) }
        publishJump(target, scrollOffsetPx = 0, half = half)
    }

    fun jumpToPage(page: Int, scrollOffsetPx: Int = 0, closeOverlays: Boolean = false, chapterId: String = session.mediaId) {
        val state = session.state
        val safeOffset = scrollOffsetPx.coerceAtLeast(0)
        if (chapterId != session.mediaId) {
            chapters.jumpToAppendedChapter(chapterId, page, scrollOffsetPx, closeOverlays)
            return
        }
        if (state.pageNumbers.isEmpty()) return
        progressStore.clearPending()
        val target = nearestPageIn(state.pageNumbers, page)
        session.update {
            it.copy(
                currentPage = target,
                currentWidePageHalf = WidePageHalf.FULL,
                stripScrollOffsetPx = if (it.preferences.mode == ReaderMode.STRIP) safeOffset else it.stripScrollOffsetPx,
                pendingStripRestoreOffsetPx = if (it.preferences.mode == ReaderMode.STRIP && safeOffset > 0) safeOffset else null,
                activeSheet = if (closeOverlays) ReaderSheet.NONE else it.activeSheet,
                activeQuickPanel = if (closeOverlays) ReaderQuickPanel.NONE else it.activeQuickPanel,
            )
        }
        publishJump(target, safeOffset, WidePageHalf.FULL)
    }

    private fun publishJump(target: Int, scrollOffsetPx: Int, half: WidePageHalf) {
        val visible = session.state.currentSheetPages.toSet()
        pageBuffer.current()?.updateWindow(page = target, visible = visible)
        session.tryEmitEvent(ReaderEvent.ScrollToPage(target, scrollOffsetPx, chapterId = session.mediaId, wideHalf = half))
        progressStore.schedule(page = target, scrollOffsetPx = scrollOffsetPx)
        queue.onPageChanged(target)
    }

    fun retryPage(pageNumber: Int) {
        pageBuffer.current()?.retry(pageNumber)
    }

    fun refreshSpreadWindow() {
        val state = session.state
        val visible = state.spreadNavigator?.sheetFor(state.currentPage)?.toSet() ?: setOf(state.currentPage)
        pageBuffer.current()?.updateWindow(page = state.currentPage, visible = visible)
    }

    fun onSpreadSheetChanged(sheet: List<Int>) {
        if (sheet.isEmpty()) return
        val current = session.state.currentPage
        onVisiblePagesChanged(if (current in sheet) current else sheet.first(), sheet.toSet(), scrollOffsetPx = 0)
    }

    private companion object {
        /** Decode headroom for pinch zoom; full-page decode beyond 2x would only add memory. */
        const val VIEWPORT_ZOOM_FACTOR = 2L
        const val MAX_VIEWPORT_DECODE_PIXELS = 16_000_000L
    }
}
