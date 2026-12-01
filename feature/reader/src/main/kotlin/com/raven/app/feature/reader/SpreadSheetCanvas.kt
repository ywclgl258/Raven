package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ColorFilter
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.model.ReaderFit
import kotlinx.coroutines.flow.SharedFlow

/**
 * Landscape dual-page spread sheet rendering 1 or 2 pages side-by-side inside a unified
 * zoomable/pannable surface.
 */
@Composable
internal fun SpreadSheetCanvas(
    sheetKey: Any,
    sheetPages: List<Int>,
    pagesMap: Map<Int, LoadedReaderPage>,
    errorsMap: Map<Int, String>,
    cropPercent: Int,
    colorFilter: ColorFilter?,
    autoTrimForPage: (Int) -> NormalizedCropRect,
    onSingleTap: () -> Unit,
    onRetryPage: (Int) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tapZoneConfig: TapZoneConfig = TapZoneConfig(),
    smartEdgeBackground: Boolean = false,
    bookPostureSplit: BookPostureSplit? = null,
    onPreviousPage: () -> Unit = {},
    onNextPage: () -> Unit = {},
    keyboardZoomSteps: SharedFlow<Float>? = null,
) {
    if (sheetPages.size == 1) {
        val pageNum = sheetPages.first()
        PagedReaderCanvas(
            pageKey = sheetKey,
            pageNumber = pageNum,
            loadedPage = pagesMap[pageNum],
            errorMessage = errorsMap[pageNum],
            fit = ReaderFit.HEIGHT,
            cropPercent = cropPercent,
            colorFilter = colorFilter,
            autoTrim = autoTrimForPage(pageNum),
            onSingleTap = onSingleTap,
            onRetry = { onRetryPage(pageNum) },
            onZoomedChanged = onZoomedChanged,
            tapZoneConfig = tapZoneConfig,
            smartEdgeBackground = smartEdgeBackground,
            onPreviousPage = onPreviousPage,
            onNextPage = onNextPage,
            modifier = modifier,
            keyboardZoomSteps = keyboardZoomSteps,
        )
        return
    }

    val transform = rememberReaderZoomState(sheetKey)

    val sampleBitmap = sheetPages.firstNotNullOfOrNull { pagesMap[it]?.bitmap }
    val spreadBgColor = rememberCanvasBackground(sheetKey, sampleBitmap, smartEdgeBackground, "spreadCanvasEdgeBg")
    SpreadZoomEffects(transform, sheetKey, cropPercent, keyboardZoomSteps, onZoomedChanged)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(spreadBgColor)
            .clipToBounds()
            .readerCanvasGestures(
                sheetKey, transform, ReaderCanvasGestureGeometry(ReaderFit.HEIGHT, cropPercent),
                onTap = { tap ->
                    handleReaderCanvasTap(tap, transform.viewportSize, tapZoneConfig, false, onSingleTap, onPreviousPage, onNextPage)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        ReaderSpreadPages(
            sheetPages, pagesMap, errorsMap, cropPercent, colorFilter, autoTrimForPage,
            onRetryPage, bookPostureSplit, transform,
        )
    }
}
