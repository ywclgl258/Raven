package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ColorFilter
import com.raven.app.core.designsystem.theme.ReaderSurfacePalette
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
    tapZoneActions: TapZoneActionsMap? = null,
    smartEdgeBackground: Boolean = false,
    surface: ReaderSurfacePalette,
    bookPostureSplit: BookPostureSplit? = null,
    rtl: Boolean = false,
    onPreviousPage: () -> Unit = {},
    onNextPage: () -> Unit = {},
    keyboardZoomSteps: SharedFlow<Float>? = null,
) {
    if (sheetPages.size == 1) {
        SpreadSinglePage(
            sheetKey, sheetPages.first(), pagesMap, errorsMap, cropPercent, colorFilter, autoTrimForPage,
            onSingleTap, onRetryPage, onZoomedChanged, modifier, tapZoneConfig, tapZoneActions,
            smartEdgeBackground, surface, rtl, onPreviousPage, onNextPage, keyboardZoomSteps,
        )
        return
    }

    val transform = rememberReaderZoomState(sheetKey)
    val sampleBitmap = sheetPages.firstNotNullOfOrNull { pagesMap[it]?.bitmap }
    val spreadBgColor = rememberCanvasBackground(
        key = sheetKey,
        bitmap = sampleBitmap,
        sample = smartEdgeBackground && surface.supportsSmartEdge,
        label = "spreadCanvasEdgeBg",
        fallback = surface.canvas,
    )
    SpreadZoomEffects(transform, sheetKey, cropPercent, keyboardZoomSteps, onZoomedChanged)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(spreadBgColor)
            .clipToBounds()
            .readerCanvasGestures(
                sheetKey, transform, ReaderCanvasGestureGeometry(ReaderFit.HEIGHT, cropPercent),
                onTap = { tap ->
                    handleReaderCanvasTap(
                        tap, transform.viewportSize, tapZoneConfig, rtl, onSingleTap, onPreviousPage, onNextPage,
                        customActions = tapZoneActions,
                    )
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        ReaderSpreadPages(
            spreadRenderPages(sheetPages, rtl), pagesMap, errorsMap, cropPercent, colorFilter, autoTrimForPage,
            onRetryPage, bookPostureSplit, transform,
        )
    }
}

@Composable
private fun SpreadSinglePage(
    sheetKey: Any,
    pageNum: Int,
    pagesMap: Map<Int, LoadedReaderPage>,
    errorsMap: Map<Int, String>,
    cropPercent: Int,
    colorFilter: ColorFilter?,
    autoTrimForPage: (Int) -> NormalizedCropRect,
    onSingleTap: () -> Unit,
    onRetryPage: (Int) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    modifier: Modifier,
    tapZoneConfig: TapZoneConfig,
    tapZoneActions: TapZoneActionsMap?,
    smartEdgeBackground: Boolean,
    surface: ReaderSurfacePalette,
    rtl: Boolean,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    keyboardZoomSteps: SharedFlow<Float>?,
) {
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
        tapZoneActions = tapZoneActions,
        isRtl = rtl,
        smartEdgeBackground = smartEdgeBackground,
        canvasBackground = surface.canvas,
        supportsSmartEdge = surface.supportsSmartEdge,
        onPreviousPage = onPreviousPage,
        onNextPage = onNextPage,
        modifier = modifier,
        keyboardZoomSteps = keyboardZoomSteps,
    )
}
