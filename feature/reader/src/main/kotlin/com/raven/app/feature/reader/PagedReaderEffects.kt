package com.raven.app.feature.reader

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun PagedReaderEffects(
    uiState: ReaderUiState,
    events: SharedFlow<ReaderEvent>,
    onLogicalPageChanged: (Int, WidePageHalf) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    pagerState: PagerState,
    logicalPages: List<LogicalReaderPage>,
    isZoomedState: MutableState<Boolean>,
) {
    var isZoomed by isZoomedState
    var isRealigning by remember { mutableStateOf(false) }
    val currentLogicalPages by rememberUpdatedState(logicalPages)
    val currentPageState by rememberUpdatedState(uiState.currentPage)
    val currentHalfState by rememberUpdatedState(uiState.currentWidePageHalf)
    val currentOnLogicalPageChanged by rememberUpdatedState(onLogicalPageChanged)

    // When a wide image finishes decoding and splits into two virtual halves, realign the pager
    // to the active page under an alignment lock so the reader never jumps to an adjacent page.
    LaunchedEffect(logicalPages, uiState.currentPage, uiState.currentWidePageHalf) {
        if (logicalPages.isEmpty() || pagerState.isScrollInProgress) return@LaunchedEffect
        val targetIdx = findLogicalPageIndex(logicalPages, uiState.currentPage, uiState.currentWidePageHalf)
            .coerceIn(0, logicalPages.lastIndex)
        if (pagerState.currentPage != targetIdx) {
            isRealigning = true
            try {
                pagerState.scrollToPage(targetIdx)
            } finally {
                isRealigning = false
            }
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collectLatest { idx ->
                if (isRealigning) return@collectLatest
                val entry = currentLogicalPages.getOrNull(idx) ?: return@collectLatest
                if (entry.pageNumber != currentPageState || entry.half != currentHalfState) {
                    isZoomed = false
                    onZoomedChanged(false)
                }
                currentOnLogicalPageChanged(entry.pageNumber, entry.half)
            }
    }

    LaunchedEffect(events) {
        events.collect { event ->
            if (event is ReaderEvent.ScrollToPage) {
                val pages = currentLogicalPages
                val idx = findLogicalPageIndex(pages, event.page, event.wideHalf)
                if (idx in pages.indices && pagerState.currentPage != idx) {
                    isZoomed = false
                    onZoomedChanged(false)
                    isRealigning = true
                    try {
                        pagerState.scrollToPage(idx)
                    } finally {
                        isRealigning = false
                    }
                }
            }
        }
    }
}
