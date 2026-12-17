package com.raven.app.feature.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.media.reader.PanLimit
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.media.reader.ReaderGeometry
import com.raven.app.core.media.reader.SourceCropBounds
import com.raven.app.core.model.ReaderFit

internal class ReaderCanvasGestureGeometry(
    val fit: ReaderFit,
    val cropPercent: Int,
    val source: SourceCropBounds? = null,
    val singlePage: Boolean = false,
) {
    fun limit(size: IntSize, zoom: Float): PanLimit {
        if (size.width <= 0 || size.height <= 0 || (singlePage && source == null)) return PanLimit.ZERO
        return ReaderGeometry.computePanLimit(
            bitmapWidth = source?.width ?: size.width, bitmapHeight = source?.height ?: size.height,
            containerWidth = size.width, containerHeight = size.height,
            fit = fit, cropPercent = cropPercent, zoom = zoom,
        )
    }
}

@Composable
internal fun Modifier.readerCanvasGestures(
    key: Any,
    transform: ReaderZoomState,
    geometry: ReaderCanvasGestureGeometry,
    onTap: (Offset) -> Unit,
    anchorDoubleTap: Boolean = true,
    isRtl: Boolean = false,
    onVerticalOverflow: ((Float) -> Unit)? = null,
    onHorizontalEdgeTurn: ((Int) -> Unit)? = null,
): Modifier {
    val currentGeometry by rememberUpdatedState(geometry)
    val currentTap by rememberUpdatedState(onTap)
    val currentIsRtl by rememberUpdatedState(isRtl)
    val currentVerticalOverflow by rememberUpdatedState(onVerticalOverflow)
    val currentHorizontalEdgeTurn by rememberUpdatedState(onHorizontalEdgeTurn)
    val scope = rememberCoroutineScope()
    val motionReduced by rememberUpdatedState(LocalMotionReduced.current)
    return onSizeChanged { transform.viewportSize = it }
        .pointerInput(key, transform) {
            detectTapGestures(
                onTap = { currentTap(it) },
                onDoubleTap = { tap ->
                    val nextZoom = ReaderGeometry.toggleDoubleTapZoom(transform.zoom)
                    val size = transform.viewportSize
                    val target = when {
                        nextZoom <= ReaderGeometry.MIN_ZOOM -> PanOffset.ZERO
                        !anchorDoubleTap || size.width <= 0 || size.height <= 0 ||
                            (currentGeometry.singlePage && currentGeometry.source == null) -> transform.pan
                        else -> {
                            val ratio = nextZoom / transform.zoom.coerceAtLeast(ReaderGeometry.MIN_ZOOM)
                            ReaderGeometry.clampPan(
                                PanOffset(
                                    transform.pan.x * ratio + (size.width / 2f - tap.x) * (ratio - 1f),
                                    transform.pan.y * ratio + (size.height / 2f - tap.y) * (ratio - 1f),
                                ),
                                currentGeometry.limit(size, nextZoom),
                            )
                        }
                    }
                    transform.animateTo(nextZoom, target, motionReduced, scope)
                },
            )
        }
        .pointerInput(key, transform) {
            awaitEachGesture {
                // Pass null through when no handler is installed: wrapping `null` into a
                // non-null lambda makes the strip reader treat every edge drag as a page turn.
                val overflow = currentVerticalOverflow?.let { callback -> { delta: Float -> callback(delta) } }
                val edgeTurn = currentHorizontalEdgeTurn?.let { callback -> { dir: Int -> callback(dir) } }
                val turned = trackReaderTransform(
                    transform = transform,
                    isRtl = currentIsRtl,
                    onVerticalOverflow = overflow,
                    onHorizontalEdgeTurn = edgeTurn,
                ) { currentGeometry }
                if (turned) consumeRemainingTransformMoves()
            }
        }
}

/**
 * After a paged edge turn fires, swallow the rest of the finger's move events until it lifts or
 * is cancelled so the horizontal pager underneath cannot start a second page turn.
 */
internal suspend fun AwaitPointerEventScope.consumeRemainingTransformMoves() {
    while (true) {
        val event = awaitPointerEvent()
        val anyPressed = event.changes.any { it.pressed }
        event.changes.forEach { change ->
            if (change.positionChanged() || change.changedToUpIgnoreConsumed()) change.consume()
        }
        if (!anyPressed) return
    }
}

internal fun handleReaderCanvasTap(
    tap: Offset, size: IntSize, config: TapZoneConfig, isRtl: Boolean,
    onSingleTap: () -> Unit, onPreviousPage: () -> Unit, onNextPage: () -> Unit,
    customActions: TapZoneActionsMap? = null,
) {
    if (size.width <= 0 || size.height <= 0) {
        onSingleTap()
        return
    }
    val xFraction = tap.x / size.width
    val yFraction = tap.y / size.height
    // A custom map wins over the preset only for regions it defines; unmapped regions and the
    // whole map being absent fall through to the preset hit-test. `NONE` swallows the tap.
    when (val custom = resolveCustomTapAction(xFraction, yFraction, customActions)) {
        CustomTapResolution.Fallback -> Unit
        CustomTapResolution.Consumed -> return
        is CustomTapResolution.Action -> {
            when (custom.action) {
                TapZoneAction.PREVIOUS -> onPreviousPage()
                TapZoneAction.NEXT -> onNextPage()
                TapZoneAction.TOGGLE_CHROME -> onSingleTap()
            }
            return
        }
    }
    when (resolveTapZoneAction(xFraction, yFraction, config, isRtl)) {
        TapZoneAction.PREVIOUS -> onPreviousPage()
        TapZoneAction.NEXT -> onNextPage()
        TapZoneAction.TOGGLE_CHROME -> onSingleTap()
    }
}
