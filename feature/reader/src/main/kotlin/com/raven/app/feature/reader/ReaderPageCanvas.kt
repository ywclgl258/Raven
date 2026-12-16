package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.model.ReaderFit

internal const val STRIP_MIN_ASPECT_RATIO = 0.20f

internal const val STRIP_MAX_ASPECT_RATIO = 3.0f

internal const val DEFAULT_PAGE_ASPECT_RATIO = 0.72f

/**
 * Interactive single-page viewport supporting:
 * - Single tap -> toggle chrome & immersive system bars
 * - Double tap -> `1x / 2x` zoom toggle via [ReaderGeometry.toggleDoubleTapZoom]
 * - Pinch zoom (`1f..5f`) + strictly clamped pan via [ReaderGeometry.computePanLimit] / [ReaderGeometry.clampPan]
 * - Manual crop (`0..20%`) and [ReaderFit] (`WIDTH`, `HEIGHT`, `ORIGINAL`)
 * - Automatic zoom/pan reset when [ReaderPageContent.pageKey] changes
 * - Clean gesture coexistence with parent `HorizontalPager` when `zoom == 1f`.
 */
@Composable
internal fun PagedReaderCanvas(
    page: ReaderPageContent,
    actions: ReaderCanvasActions,
    viewport: ReaderCanvasViewport,
    modifier: Modifier = Modifier,
    canvasBackground: Color = LocalRavenColors.current.canvas,
) {
    val transform = rememberReaderZoomState(page.pageKey)

    val canvasBgColor = rememberCanvasBackground(
        key = page.pageKey,
        bitmap = page.loadedPage?.bitmap,
        sample = viewport.smartEdgeBackground && viewport.supportsSmartEdge,
        label = "pagedCanvasEdgeBg",
        fallback = canvasBackground,
    )

    val source = rememberPageSourceBounds(page.loadedPage, page.autoTrim, viewport.isRtl, viewport.widePageHalf)

    PageZoomEffects(
        transform, page.pageKey, page.fit, page.cropPercent, source,
        viewport.keyboardZoomSteps, actions.onZoomedChanged,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(canvasBgColor)
            .clipToBounds()
            .readerCanvasGestures(
                page.pageKey, transform,
                ReaderCanvasGestureGeometry(page.fit, page.cropPercent, source, singlePage = true),
                onTap = { tap ->
                    handleReaderCanvasTap(
                        tap, transform.viewportSize, viewport.tapZoneConfig, viewport.isRtl,
                        actions.onSingleTap, actions.onPreviousPage, actions.onNextPage,
                        customActions = viewport.tapZoneActions,
                    )
                },
                isRtl = viewport.isRtl,
                onHorizontalEdgeTurn = { dir -> if (dir > 0) actions.onNextPage() else actions.onPreviousPage() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        ReaderPageImage(
            page.pageNumber, page.loadedPage, page.errorMessage, page.fit, page.cropPercent, page.colorFilter,
            actions.onRetry, transform, source,
        )
    }
}
