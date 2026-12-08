package com.raven.app.feature.reader

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.key
import kotlinx.coroutines.flow.SharedFlow

@Composable
internal fun PagedHorizontalViewport(
    reverseLayout: Boolean,
    uiState: ReaderUiState,
    events: SharedFlow<ReaderEvent>,
    onLogicalPageChanged: (Int, WidePageHalf) -> Unit,
    onSingleTap: () -> Unit,
    onRetryPage: (Int) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    keyboardZoomSteps: SharedFlow<Float>,
) {
    val logicalPages = remember(uiState.pageNumbers, uiState.pageAspectRatios, uiState.autoSplitWidePages, uiState.preferences.mode) {
        uiState.logicalPages
    }
    val colorFilter = rememberReaderColorFilter(uiState.preferences)
    key(reverseLayout, uiState.pageNumbers.size) {
        val initialIdx = remember {
            findLogicalPageIndex(logicalPages, uiState.currentPage, uiState.currentWidePageHalf)
                .coerceIn(0, (logicalPages.size - 1).coerceAtLeast(0))
        }
        val pagerState = rememberPagerState(initialPage = initialIdx) { logicalPages.size }
        val isZoomedState = remember { mutableStateOf(false) }
        PagedReaderEffects(
            uiState, events, onLogicalPageChanged, onZoomedChanged, pagerState, logicalPages,
            isZoomedState,
        )

        PagedReaderPages(
            reverseLayout, uiState, onSingleTap, onRetryPage, onZoomedChanged, onPreviousPage,
            onNextPage, keyboardZoomSteps, colorFilter, pagerState, logicalPages,
            isZoomedState, ReaderPageAnimation.fromId(uiState.preferences.pageAnimation),
        )
    }
}
