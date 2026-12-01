package com.raven.app.feature.reader

import com.raven.app.core.model.ReaderMode

internal class ReaderPageNavigation(
    private val session: ReaderSession,
    private val viewport: ReaderViewportController,
    private val chapters: ReaderSerialChapterController,
) {
    fun onStripEndReached(stopScrolling: () -> Unit) = session.state.handleStripEnd(
        stopScrolling = stopScrolling,
        notice = session::notice,
        appendNext = { chapters.preloadNextSerialChapterIfNeeded() },
        reportLastPage = viewport::onVisiblePagesChanged,
        openQueueNext = { showQueueNextIfAvailable(session.state) },
        requestNextChapter = chapters::requestNextChapterAtBoundary,
    )

    fun navigateAdjacentPage(forward: Boolean): Boolean {
        val state = session.state
        if (state.preferences.mode == ReaderMode.STRIP && state.appendedChapters.isNotEmpty()) {
            return stepContinuousStrip(state, forward, boundary = false)
        }
        if (state.usesWidePageHalves()) {
            val nextLogical = adjacentLogicalPage(state.logicalPages, state.currentPage, state.currentWidePageHalf, forward)
            if (nextLogical != null) {
                viewport.jumpToLogicalPage(nextLogical.pageNumber, nextLogical.half)
                return true
            }
            return forward && openNextAtBoundary(state)
        }
        val nav = state.spreadNavigator ?: return false
        val target = nav.adjacentPage(currentPage = state.currentPage, forward = forward)
        if (target != null) {
            viewport.jumpToPage(target)
            return true
        }
        return forward && openNextAtBoundary(state)
    }

    /** Volume key paging supports reverse direction, wide-page halves and long-press boundaries. */
    fun handleVolumeKey(up: Boolean, isLongPress: Boolean): Boolean {
        val state = session.state
        if (!state.preferences.volumeKeyPaging || state.pageNumbers.isEmpty()) return false
        val forward = if (state.preferences.reverseVolumeKeys) up else !up
        if (state.preferences.mode == ReaderMode.STRIP && state.appendedChapters.isNotEmpty()) {
            stepContinuousStrip(state, forward, boundary = isLongPress)
            return true
        }
        if (state.usesWidePageHalves()) {
            val logical = state.logicalPages
            val target = if (isLongPress) {
                if (forward) logical.lastOrNull() else logical.firstOrNull()
            } else {
                adjacentLogicalPage(logical, state.currentPage, state.currentWidePageHalf, forward)
            }
            if (target != null) {
                viewport.jumpToLogicalPage(target.pageNumber, target.half)
            } else if (forward) {
                openNextAtBoundary(state)
            }
            return true
        }
        val nav = state.spreadNavigator ?: return false
        val target = if (isLongPress) nav.boundaryPage(forward) else nav.adjacentPage(state.currentPage, forward)
        if (target != null) {
            viewport.jumpToPage(target)
        } else if (forward) {
            openNextAtBoundary(state)
        }
        return true
    }

    private fun stepContinuousStrip(state: ReaderUiState, forward: Boolean, boundary: Boolean): Boolean {
        val ordered = buildList {
            add(state.mediaId to state.pageNumbers)
            state.appendedChapters.forEach { add(it.mediaId to it.pageNumbers) }
        }
        val activeId = state.displayMediaId
        val activeIdx = ordered.indexOfFirst { it.first == activeId }.takeIf { it >= 0 } ?: 0
        val (chapId, chapPages) = ordered[activeIdx]
        if (chapPages.isEmpty()) return false
        if (boundary) {
            val target = if (forward) chapPages.last() else chapPages.first()
            viewport.jumpToPage(page = target, chapterId = chapId)
            return true
        }
        val curPage = state.displayCurrentPage
        val curPageIdx = chapPages.indexOf(curPage).takeIf { it >= 0 }
            ?: chapPages.indexOf(nearestPageIn(chapPages, curPage)).coerceAtLeast(0)
        val step = if (forward) 1 else -1
        val nextIdx = curPageIdx + step
        if (nextIdx in chapPages.indices) {
            viewport.jumpToPage(page = chapPages[nextIdx], chapterId = chapId)
            return true
        }
        val neighbor = ordered.getOrNull(activeIdx + step)
        if (neighbor != null && neighbor.second.isNotEmpty()) {
            val targetPage = if (forward) neighbor.second.first() else neighbor.second.last()
            viewport.jumpToPage(page = targetPage, chapterId = neighbor.first)
            return true
        }
        return forward && openNextAtBoundary(state)
    }

    private fun openNextAtBoundary(state: ReaderUiState): Boolean =
        showQueueNextIfAvailable(state) || chapters.requestNextChapterAtBoundary()

    private fun showQueueNextIfAvailable(state: ReaderUiState): Boolean {
        if (state.queueSession?.hasNext != true) return false
        session.update { it.copy(showQueueNextCard = true) }
        return true
    }

    private fun ReaderUiState.usesWidePageHalves(): Boolean =
        autoSplitWidePages && (preferences.mode == ReaderMode.LTR || preferences.mode == ReaderMode.RTL)
}
