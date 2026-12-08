package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.model.ReaderFit
import kotlinx.coroutines.flow.SharedFlow

internal const val STRIP_MIN_ASPECT_RATIO = 0.20f

internal const val STRIP_MAX_ASPECT_RATIO = 3.0f

internal const val DEFAULT_PAGE_ASPECT_RATIO = 0.72f

/**
 * Interactive single-page viewport supporting:
 * - Single tap -> toggle chrome & immersive system bars
 * - Double tap -> `1x / 2x` zoom toggle via [ReaderGeometry.toggleDoubleTapZoom]
 * - Pinch zoom (`1f..5f`) + strictly clamped pan via [ReaderGeometry.computePanLimit] / [ReaderGeometry.clampPan]
 * - Manual crop (`0..20%`) and [ReaderFit] (`WIDTH`, `HEIGHT`, `ORIGINAL`)
 * - Automatic zoom/pan reset when [pageKey] changes
 * - Clean gesture coexistence with parent `HorizontalPager` when `zoom == 1f`.
 */
@Composable
internal fun PagedReaderCanvas(
    pageKey: Any,
    pageNumber: Int,
    loadedPage: LoadedReaderPage?,
    errorMessage: String?,
    fit: ReaderFit,
    cropPercent: Int,
    colorFilter: ColorFilter?,
    autoTrim: NormalizedCropRect,
    onSingleTap: () -> Unit,
    onRetry: () -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tapZoneConfig: TapZoneConfig = TapZoneConfig(),
    tapZoneActions: TapZoneActionsMap? = null,
    isRtl: Boolean = false,
    widePageHalf: WidePageHalf = WidePageHalf.FULL,
    smartEdgeBackground: Boolean = false,
    canvasBackground: Color = LocalRavenColors.current.canvas,
    supportsSmartEdge: Boolean = true,
    onPreviousPage: () -> Unit = {},
    onNextPage: () -> Unit = {},
    keyboardZoomSteps: SharedFlow<Float>? = null,
) {
    val transform = rememberReaderZoomState(pageKey)

    val canvasBgColor = rememberCanvasBackground(
        key = pageKey,
        bitmap = loadedPage?.bitmap,
        sample = smartEdgeBackground && supportsSmartEdge,
        label = "pagedCanvasEdgeBg",
        fallback = canvasBackground,
    )

    val source = rememberPageSourceBounds(loadedPage, autoTrim, isRtl, widePageHalf)

    PageZoomEffects(transform, pageKey, fit, cropPercent, source, keyboardZoomSteps, onZoomedChanged)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(canvasBgColor)
            .clipToBounds()
            .readerCanvasGestures(
                pageKey, transform, ReaderCanvasGestureGeometry(fit, cropPercent, source, singlePage = true),
                onTap = { tap ->
                    handleReaderCanvasTap(
                        tap, transform.viewportSize, tapZoneConfig, isRtl, onSingleTap, onPreviousPage, onNextPage,
                        customActions = tapZoneActions,
                    )
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        ReaderPageImage(
            pageNumber, loadedPage, errorMessage, fit, cropPercent, colorFilter, onRetry,
            transform, source,
        )
    }
}
