package com.raven.app.feature.reader

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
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

internal suspend fun AwaitPointerEventScope.trackReaderTransform(
    transform: ReaderZoomState,
    isRtl: Boolean = false,
    onVerticalOverflow: ((Float) -> Unit)? = null,
    onHorizontalEdgeTurn: ((Int) -> Unit)? = null,
    geometry: () -> ReaderCanvasGestureGeometry,
) {
    awaitFirstDown(requireUnconsumed = false)
    transform.doubleTapAnimJob?.cancel()
    var gestureZooming = false
    val touchSlop = viewConfiguration.touchSlop
    val edgeThresholdPx = 72.dp.toPx()
    var accumZoom = 1f
    var accumPanX = 0f
    var accumPanY = 0f
    var edgeOverscrollX = 0f

    do {
        val event = awaitPointerEvent()
        val canceled = event.changes.any { it.isConsumed }
        if (!canceled) {
            val activePointers = event.changes.count { it.pressed }
            if (activePointers >= 2) edgeOverscrollX = 0f
            val zoomChange = event.calculateZoom()
            val panChange = event.calculatePan()
            val config = geometry()

            val currentLimit = config.limit(transform.viewportSize, transform.zoom)

            if (!gestureZooming) {
                accumZoom *= zoomChange
                accumPanX += panChange.x
                accumPanY += panChange.y
                val centroidSize = event.calculateCentroidSize(useCurrent = false)
                val zoomMotion = abs(1f - accumZoom) * centroidSize
                val panMotion = kotlin.math.hypot(accumPanX, accumPanY)
                val canVerticalOverflowPan = currentLimit.maxY > 4f && abs(accumPanY) > abs(accumPanX) * 1.15f && panMotion > touchSlop
                val canHorizontalOverflowPan = currentLimit.maxX > 4f && (
                    (transform.pan.x < currentLimit.maxX - 1f && accumPanX > 0f) ||
                        (transform.pan.x > -currentLimit.maxX + 1f && accumPanX < 0f)
                    ) && abs(accumPanX) > abs(accumPanY) && panMotion > touchSlop
                if (activePointers >= 2 && (zoomMotion > touchSlop || abs(1f - accumZoom) > 0.03f)) {
                    gestureZooming = true
                } else if (transform.zoom > ReaderGeometry.MIN_ZOOM + 0.01f && panMotion > touchSlop) {
                    gestureZooming = true
                } else if (config.singlePage && (canVerticalOverflowPan || canHorizontalOverflowPan)) {
                    gestureZooming = true
                }
            }

            if (gestureZooming) {
                val prevZoom = transform.zoom
                val nextZoom = ReaderGeometry.clampZoom(prevZoom * zoomChange)
                val limit = config.limit(transform.viewportSize, nextZoom)
                val atBase = nextZoom <= ReaderGeometry.MIN_ZOOM + 0.005f
                val reset = atBase && (!config.singlePage || (limit.maxX <= 1f && limit.maxY <= 1f))
                val centroid = if (activePointers >= 2) event.calculateCentroid(useCurrent = false) else Offset.Unspecified
                val rawPan = computeAnchoredPinchPan(transform.pan, prevZoom, nextZoom, centroid, panChange, transform.viewportSize)
                val nextPan = if (reset) PanOffset.ZERO else ReaderGeometry.clampPan(rawPan, limit)

                if (!reset && onVerticalOverflow != null && prevZoom > ReaderGeometry.MIN_ZOOM + 0.01f && activePointers == 1) {
                    val overflowY = computeVerticalPanOverflow(rawPan.y, nextPan.y)
                    if (abs(overflowY) > 0.5f) onVerticalOverflow(-overflowY / nextZoom)
                }

                if (!reset && onHorizontalEdgeTurn != null && prevZoom > ReaderGeometry.MIN_ZOOM + 0.01f && activePointers == 1) {
                    val overflowX = rawPan.x - nextPan.x
                    if ((edgeOverscrollX > 0f && panChange.x < -0.5f) || (edgeOverscrollX < 0f && panChange.x > 0.5f)) {
                        edgeOverscrollX = 0f
                    } else if (abs(overflowX) > 0.5f && abs(panChange.x) >= abs(panChange.y)) {
                        edgeOverscrollX += overflowX
                    } else if (abs(overflowX) <= 0.5f) {
                        edgeOverscrollX = 0f
                    }
                    val turnDir = resolveHorizontalEdgeTurnDirection(edgeOverscrollX, edgeThresholdPx, isRtl)
                    if (turnDir != 0) {
                        transform.zoom = ReaderGeometry.MIN_ZOOM
                        transform.pan = PanOffset.ZERO
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                        onHorizontalEdgeTurn(turnDir)
                        break
                    }
                }

                transform.zoom = nextZoom
                transform.pan = nextPan
                event.changes.forEach { change ->
                    if (change.positionChanged()) change.consume()
                }
            }
        }
    } while (!canceled && event.changes.any { it.pressed })
}
