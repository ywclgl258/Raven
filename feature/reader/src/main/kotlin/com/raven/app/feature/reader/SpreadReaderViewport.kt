package com.raven.app.feature.reader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.flow.SharedFlow

@Composable
internal fun SpreadReaderViewport(
    navigator: ReaderSpreadLayout,
    uiState: ReaderUiState,
    events: SharedFlow<ReaderEvent>,
    onSheetChanged: (List<Int>) -> Unit,
    onSingleTap: () -> Unit,
    onRetryPage: (Int) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    keyboardZoomSteps: SharedFlow<Float>,
) {
    val sheets = navigator.sheets
    val colorFilter = rememberReaderColorFilter(uiState.preferences)
    val isZoomedState = remember { mutableStateOf(false) }
    var isZoomed by isZoomedState
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    val bookPostureSplit = rememberBookPostureSplit(viewportWidthPx)
    val surface = rememberReaderSurfacePalette(uiState)

    key(uiState.spreadRtl) {
        val initialSheet = remember {
            navigator.sheetIndex(uiState.currentPage).coerceIn(0, (sheets.size - 1).coerceAtLeast(0))
        }
        val pagerState = rememberPagerState(initialPage = initialSheet) { sheets.size }
        SpreadReaderEffects(
            navigator, uiState, events, onSheetChanged, onZoomedChanged, pagerState, sheets,
            isZoomedState,
        )

        HorizontalPager(
            state = pagerState,
            reverseLayout = uiState.spreadRtl,
            userScrollEnabled = !isZoomed,
            beyondViewportPageCount = 1,
            key = { idx -> sheets[idx].joinToString("-") },
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { viewportWidthPx = it.width },
        ) { idx ->
        val sheet = sheets[idx]
        SpreadSheetCanvas(
            sheet = ReaderSpreadSheet(
                sheetKey = "spread_${sheet.joinToString("-")}",
                sheetPages = sheet,
                pagesMap = uiState.bufferState.pages,
                errorsMap = uiState.bufferState.errors,
                cropPercent = uiState.preferences.cropPercent,
                colorFilter = colorFilter,
                autoTrimForPage = { page ->
                    uiState.pageTrim(uiState.mediaId, page, uiState.bufferState.pages[page]?.bitmap)
                },
            ),
            actions = ReaderSpreadActions(
                onSingleTap = onSingleTap,
                onRetryPage = onRetryPage,
                onZoomedChanged = { zoomed ->
                    if (pagerState.currentPage == idx) {
                        isZoomed = zoomed
                        onZoomedChanged(zoomed)
                    }
                },
                onPreviousPage = onPreviousPage,
                onNextPage = onNextPage,
            ),
            viewport = ReaderSpreadViewport(
                tapZoneConfig = uiState.tapZoneConfig,
                tapZoneActions = uiState.tapZoneActions,
                smartEdgeBackground = uiState.preferences.smartEdgeBackground,
                surface = surface,
                bookPostureSplit = bookPostureSplit,
                rtl = uiState.spreadRtl,
                keyboardZoomSteps = keyboardZoomSteps.takeIf { pagerState.currentPage == idx },
            ),
        )
        }
    }
}
