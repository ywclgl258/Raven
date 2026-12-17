package com.raven.app.feature.reader

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.media.reader.ReaderGeometry
import kotlin.math.abs

internal fun computeAnchoredPinchPan(
    currentPan: PanOffset,
    currentZoom: Float,
    nextZoom: Float,
    centroid: Offset,
    panChange: Offset,
    viewportSize: IntSize,
): PanOffset {
    if (!centroid.isSpecified || viewportSize.width <= 0 || viewportSize.height <= 0 || currentZoom <= 0f) {
        return PanOffset(currentPan.x + panChange.x, currentPan.y + panChange.y)
    }
    val ratio = nextZoom / currentZoom
    return PanOffset(
        x = currentPan.x * ratio + (viewportSize.width * 0.5f - centroid.x) * (ratio - 1f) + panChange.x,
        y = currentPan.y * ratio + (viewportSize.height * 0.5f - centroid.y) * (ratio - 1f) + panChange.y,
    )
}

internal fun computeVerticalPanOverflow(rawPanY: Float, clampedPanY: Float): Float = rawPanY - clampedPanY

/** Returns `+1` for next page, `-1` for previous page, or `0` if threshold is not reached. */
internal fun resolveHorizontalEdgeTurnDirection(
    accumulatedOverflowX: Float,
    thresholdPx: Float,
    isRtl: Boolean,
): Int {
    if (thresholdPx <= 0f || abs(accumulatedOverflowX) < thresholdPx) return 0
    val draggingLeft = accumulatedOverflowX < 0f
    return if (isRtl) {
        if (draggingLeft) -1 else 1
    } else {
        if (draggingLeft) 1 else -1
    }
}

/** Edge-turn thresholds and callbacks for one transform gesture. */
private class ReaderEdgeTurnConfig(
    val isRtl: Boolean,
    val edgeThresholdPx: Float,
    val onVerticalOverflow: ((Float) -> Unit)?,
    val onHorizontalEdgeTurn: ((Int) -> Unit)?,
)

/** Per-gesture accumulator shared across the frames of a single touch sequence. */
private class ReaderTransformGestureState(
    var gestureZooming: Boolean = false,
    var accumZoom: Float = 1f,
    var accumPanX: Float = 0f,
    var accumPanY: Float = 0f,
    var edgeOverscrollX: Float = 0f,
)

/**
 * Tracks a single transform gesture. Returns `true` when a horizontal edge turn was fired (the
 * caller must keep consuming the remaining move events until the finger lifts or cancels).
 */
internal suspend fun AwaitPointerEventScope.trackReaderTransform(
    transform: ReaderZoomState,
    isRtl: Boolean = false,
    onVerticalOverflow: ((Float) -> Unit)? = null,
    onHorizontalEdgeTurn: ((Int) -> Unit)? = null,
    geometry: () -> ReaderCanvasGestureGeometry,
): Boolean {
    awaitFirstDown(requireUnconsumed = false)
    transform.doubleTapAnimJob?.cancel()
    val touchSlop = viewConfiguration.touchSlop
    val turnConfig = ReaderEdgeTurnConfig(
        isRtl = isRtl,
        edgeThresholdPx = 72.dp.toPx(),
        onVerticalOverflow = onVerticalOverflow,
        onHorizontalEdgeTurn = onHorizontalEdgeTurn,
    )
    val state = ReaderTransformGestureState()
    var turned = false
    do {
        val event = awaitPointerEvent()
        val canceled = event.changes.any { it.isConsumed }
        if (!canceled) {
            val activePointers = event.changes.count { it.pressed }
            if (activePointers >= 2) state.edgeOverscrollX = 0f
            val config = geometry()
            if (!state.gestureZooming) {
                state.gestureZooming = shouldStartZooming(
                    transform = transform,
                    event = event,
                    config = config,
                    state = state,
                    activePointers = activePointers,
                    panChange = event.calculatePan(),
                    touchSlop = touchSlop,
                )
            }
            if (state.gestureZooming) {
                turned = applyZoomFrame(
                    transform = transform,
                    event = event,
                    config = config,
                    state = state,
                    activePointers = activePointers,
                    turnConfig = turnConfig,
                )
                if (turned) break
            }
        }
    } while (!canceled && event.changes.any { it.pressed })
    return turned
}

private fun shouldStartZooming(
    transform: ReaderZoomState,
    event: PointerEvent,
    config: ReaderCanvasGestureGeometry,
    state: ReaderTransformGestureState,
    activePointers: Int,
    panChange: Offset,
    touchSlop: Float,
): Boolean {
    val zoomChange = event.calculateZoom()
    state.accumZoom *= zoomChange
    state.accumPanX += panChange.x
    state.accumPanY += panChange.y
    val centroidSize = event.calculateCentroidSize(useCurrent = false)
    val zoomMotion = abs(1f - state.accumZoom) * centroidSize
    val panMotion = kotlin.math.hypot(state.accumPanX, state.accumPanY)
    val limit = config.limit(transform.viewportSize, transform.zoom)
    val canVerticalOverflowPan = limit.maxY > 4f &&
        abs(state.accumPanY) > abs(state.accumPanX) * 1.15f && panMotion > touchSlop
    val canHorizontalOverflowPan = limit.maxX > 4f && (
        (transform.pan.x < limit.maxX - 1f && state.accumPanX > 0f) ||
            (transform.pan.x > -limit.maxX + 1f && state.accumPanX < 0f)
        ) && abs(state.accumPanX) > abs(state.accumPanY) && panMotion > touchSlop
    return when {
        activePointers >= 2 && (zoomMotion > touchSlop || abs(1f - state.accumZoom) > 0.03f) -> true
        transform.zoom > ReaderGeometry.MIN_ZOOM + 0.01f && panMotion > touchSlop -> true
        else -> config.singlePage && (canVerticalOverflowPan || canHorizontalOverflowPan)
    }
}

/** Applies one zoom/pan frame; returns `true` when the frame triggered an edge page turn. */
private fun applyZoomFrame(
    transform: ReaderZoomState,
    event: PointerEvent,
    config: ReaderCanvasGestureGeometry,
    state: ReaderTransformGestureState,
    activePointers: Int,
    turnConfig: ReaderEdgeTurnConfig,
): Boolean {
    val isRtl = turnConfig.isRtl
    val edgeThresholdPx = turnConfig.edgeThresholdPx
    val onVerticalOverflow = turnConfig.onVerticalOverflow
    val onHorizontalEdgeTurn = turnConfig.onHorizontalEdgeTurn
    val zoomChange = event.calculateZoom()
    val panChange = event.calculatePan()
    val prevZoom = transform.zoom
    val nextZoom = ReaderGeometry.clampZoom(prevZoom * zoomChange)
    val limit = config.limit(transform.viewportSize, nextZoom)
    val atBase = nextZoom <= ReaderGeometry.MIN_ZOOM + 0.005f
    val reset = atBase && (!config.singlePage || (limit.maxX <= 1f && limit.maxY <= 1f))
    val centroid = if (activePointers >= 2) event.calculateCentroid(useCurrent = false) else Offset.Unspecified
    val rawPan = computeAnchoredPinchPan(transform.pan, prevZoom, nextZoom, centroid, panChange, transform.viewportSize)
    val nextPan = if (reset) PanOffset.ZERO else ReaderGeometry.clampPan(rawPan, limit)

    if (!reset && prevZoom > ReaderGeometry.MIN_ZOOM + 0.01f && activePointers == 1) {
        if (onVerticalOverflow != null) {
            val overflowY = computeVerticalPanOverflow(rawPan.y, nextPan.y)
            if (abs(overflowY) > 0.5f) onVerticalOverflow(-overflowY / nextZoom)
        }
        if (onHorizontalEdgeTurn != null) {
            val turnDir = accumulateHorizontalEdgeTurn(state, rawPan.x - nextPan.x, panChange, edgeThresholdPx, isRtl)
            if (turnDir != 0) {
                transform.zoom = ReaderGeometry.MIN_ZOOM
                transform.pan = PanOffset.ZERO
                event.changes.forEach { if (it.positionChanged()) it.consume() }
                onHorizontalEdgeTurn(turnDir)
                return true
            }
        }
    }

    transform.zoom = nextZoom
    transform.pan = nextPan
    event.changes.forEach { change ->
        if (change.positionChanged()) change.consume()
    }
    return false
}

/** Accumulates horizontal edge overscroll; returns the resolved turn direction (0 = none). */
private fun accumulateHorizontalEdgeTurn(
    state: ReaderTransformGestureState,
    overflowX: Float,
    panChange: Offset,
    edgeThresholdPx: Float,
    isRtl: Boolean,
): Int {
    // `overflowX = rawPan.x - nextPan.x` always points back toward the interior (opposite to the
    // drag) once the pan is pinned against an edge, so it only measures how far past the edge the
    // finger pushed; the drag direction (panChange.x) decides which page turn that maps to.
    val pushedPastEdge = abs(overflowX) > 0.5f && abs(panChange.x) >= abs(panChange.y)
    if (!pushedPastEdge) {
        state.edgeOverscrollX = 0f
    } else {
        val direction = if (panChange.x < 0f) -1f else 1f
        state.edgeOverscrollX = if (state.edgeOverscrollX * direction < 0f) {
            abs(overflowX) * direction
        } else {
            state.edgeOverscrollX + abs(overflowX) * direction
        }
    }
    return resolveHorizontalEdgeTurnDirection(state.edgeOverscrollX, edgeThresholdPx, isRtl)
}
