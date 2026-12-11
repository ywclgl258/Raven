package com.raven.app.feature.reader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.key
import kotlinx.coroutines.flow.SharedFlow

@Composable
internal fun PagedReaderPages(
    reverseLayout: Boolean,
    uiState: ReaderUiState,
    onSingleTap: () -> Unit,
    onRetryPage: (Int) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    keyboardZoomSteps: SharedFlow<Float>,
    colorFilter: ColorFilter?,
    pagerState: PagerState,
    logicalPages: List<LogicalReaderPage>,
    isZoomedState: MutableState<Boolean>,
    pageAnimation: ReaderPageAnimation = ReaderPageAnimation.SLIDE,
) {
    var isZoomed by isZoomedState
    val surface = rememberReaderSurfacePalette(uiState)
    HorizontalPager(
        state = pagerState,
        reverseLayout = reverseLayout,
        userScrollEnabled = !isZoomed,
        beyondViewportPageCount = 1,
        key = { idx -> logicalPages[idx].key },
        modifier = Modifier.fillMaxSize(),
    ) { idx ->
        val entry = logicalPages[idx]
        val pageNumber = entry.pageNumber
        val loaded = uiState.bufferState.pages[pageNumber]
        ComicPagedPage(pagerState = pagerState, pageIndex = idx, animation = pageAnimation) {
            PagedReaderCanvas(
                page = ReaderPageContent(
                    pageKey = "${if (reverseLayout) "rtl" else "ltr"}_${entry.key}",
                    pageNumber = pageNumber,
                    loadedPage = loaded,
                    errorMessage = uiState.bufferState.errors[pageNumber],
                    fit = uiState.preferences.fit,
                    cropPercent = uiState.preferences.cropPercent,
                    colorFilter = colorFilter,
                    autoTrim = uiState.pageTrim(uiState.mediaId, pageNumber, loaded?.bitmap),
                ),
                actions = ReaderCanvasActions(
                    onSingleTap = onSingleTap,
                    onRetry = { onRetryPage(pageNumber) },
                    onZoomedChanged = { zoomed ->
                        if (pagerState.currentPage == idx) {
                            isZoomed = zoomed
                            onZoomedChanged(zoomed)
                        }
                    },
                    onPreviousPage = onPreviousPage,
                    onNextPage = onNextPage,
                ),
                viewport = ReaderCanvasViewport(
                    tapZoneConfig = uiState.tapZoneConfig,
                    tapZoneActions = uiState.tapZoneActions,
                    isRtl = reverseLayout,
                    widePageHalf = entry.half,
                    smartEdgeBackground = uiState.preferences.smartEdgeBackground,
                    supportsSmartEdge = surface.supportsSmartEdge,
                    keyboardZoomSteps = keyboardZoomSteps.takeIf { pagerState.currentPage == idx },
                ),
                canvasBackground = surface.canvas,
            )
        }
    }
}
