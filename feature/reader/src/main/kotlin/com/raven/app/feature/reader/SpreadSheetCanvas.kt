package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import com.raven.app.core.model.ReaderFit

/**
 * Landscape dual-page spread sheet rendering 1 or 2 pages side-by-side inside a unified
 * zoomable/pannable surface.
 */
@Composable
internal fun SpreadSheetCanvas(
    sheet: ReaderSpreadSheet,
    actions: ReaderSpreadActions,
    viewport: ReaderSpreadViewport,
    modifier: Modifier = Modifier,
) {
    if (sheet.sheetPages.size == 1) {
        SpreadSinglePage(
            pageNum = sheet.sheetPages.first(),
            sheet = sheet,
            actions = actions,
            viewport = viewport,
            modifier = modifier,
        )
        return
    }

    val transform = rememberReaderZoomState(sheet.sheetKey)
    val sampleBitmap = sheet.sheetPages.firstNotNullOfOrNull { sheet.pagesMap[it]?.bitmap }
    val spreadBgColor = rememberCanvasBackground(
        key = sheet.sheetKey,
        bitmap = sampleBitmap,
        sample = viewport.smartEdgeBackground && viewport.surface.supportsSmartEdge,
        label = "spreadCanvasEdgeBg",
        fallback = viewport.surface.canvas,
    )
    SpreadZoomEffects(
        transform, sheet.sheetKey, sheet.cropPercent, viewport.keyboardZoomSteps, actions.onZoomedChanged,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(spreadBgColor)
            .clipToBounds()
            .readerCanvasGestures(
                sheet.sheetKey, transform, ReaderCanvasGestureGeometry(ReaderFit.HEIGHT, sheet.cropPercent),
                onTap = { tap ->
                    handleReaderCanvasTap(
                        tap, transform.viewportSize, viewport.tapZoneConfig, viewport.rtl,
                        actions.onSingleTap, actions.onPreviousPage, actions.onNextPage,
                        customActions = viewport.tapZoneActions,
                    )
                },
                isRtl = viewport.rtl,
                onHorizontalEdgeTurn = { dir -> if (dir > 0) actions.onNextPage() else actions.onPreviousPage() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        ReaderSpreadPages(
            spreadRenderPages(sheet.sheetPages, viewport.rtl), sheet.pagesMap, sheet.errorsMap,
            sheet.cropPercent, sheet.colorFilter, sheet.autoTrimForPage,
            actions.onRetryPage, viewport.bookPostureSplit, transform,
        )
    }
}

@Composable
private fun SpreadSinglePage(
    pageNum: Int,
    sheet: ReaderSpreadSheet,
    actions: ReaderSpreadActions,
    viewport: ReaderSpreadViewport,
    modifier: Modifier,
) {
    PagedReaderCanvas(
        page = ReaderPageContent(
            pageKey = sheet.sheetKey,
            pageNumber = pageNum,
            loadedPage = sheet.pagesMap[pageNum],
            errorMessage = sheet.errorsMap[pageNum],
            fit = ReaderFit.HEIGHT,
            cropPercent = sheet.cropPercent,
            colorFilter = sheet.colorFilter,
            autoTrim = sheet.autoTrimForPage(pageNum),
        ),
        actions = ReaderCanvasActions(
            onSingleTap = actions.onSingleTap,
            onRetry = { actions.onRetryPage(pageNum) },
            onZoomedChanged = actions.onZoomedChanged,
            onPreviousPage = actions.onPreviousPage,
            onNextPage = actions.onNextPage,
        ),
        viewport = ReaderCanvasViewport(
            tapZoneConfig = viewport.tapZoneConfig,
            tapZoneActions = viewport.tapZoneActions,
            isRtl = viewport.rtl,
            smartEdgeBackground = viewport.smartEdgeBackground,
            supportsSmartEdge = viewport.surface.supportsSmartEdge,
            keyboardZoomSteps = viewport.keyboardZoomSteps,
        ),
        canvasBackground = viewport.surface.canvas,
        modifier = modifier,
    )
}
