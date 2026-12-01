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
internal fun SpreadReaderEffects(
    navigator: ReaderSpreadLayout,
    uiState: ReaderUiState,
    events: SharedFlow<ReaderEvent>,
    onSheetChanged: (List<Int>) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    pagerState: PagerState,
    sheets: List<List<Int>>,
    isZoomedState: MutableState<Boolean>,
) {
    var isZoomed by isZoomedState
    var isRealigningSheets by remember { mutableStateOf(false) }
    val currentSheets by rememberUpdatedState(sheets)
    val currentPageState by rememberUpdatedState(uiState.currentPage)
    val currentNavigator by rememberUpdatedState(navigator)
    val currentOnSheetChanged by rememberUpdatedState(onSheetChanged)

    LaunchedEffect(sheets, uiState.currentPage) {
        val targetIdx = resolveSpreadRealignmentTarget(
            sheets = sheets,
            currentPage = uiState.currentPage,
            pagerIndex = pagerState.currentPage,
            isUserScrolling = pagerState.isScrollInProgress,
        ) ?: return@LaunchedEffect
        isRealigningSheets = true
        try {
            pagerState.scrollToPage(targetIdx)
        } finally {
            isRealigningSheets = false
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collectLatest { idx ->
                if (isRealigningSheets) return@collectLatest
                val sheet = currentSheets.getOrNull(idx) ?: return@collectLatest
                if (currentPageState !in sheet) {
                    isZoomed = false
                    onZoomedChanged(false)
                }
                currentOnSheetChanged(sheet)
            }
    }

    LaunchedEffect(events) {
        events.collect { event ->
            if (event is ReaderEvent.ScrollToPage) {
                val latestSheets = currentSheets
                val idx = currentNavigator.sheetIndex(event.page)
                if (idx in latestSheets.indices && pagerState.currentPage != idx) {
                    isZoomed = false
                    onZoomedChanged(false)
                    isRealigningSheets = true
                    try {
                        pagerState.scrollToPage(idx)
                    } finally {
                        isRealigningSheets = false
                    }
                }
            }
        }
    }
}
