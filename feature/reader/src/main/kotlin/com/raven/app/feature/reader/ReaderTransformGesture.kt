package com.raven.app.feature.reader

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.positionChanged
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.media.reader.ReaderGeometry
import kotlin.math.abs

internal suspend fun AwaitPointerEventScope.trackReaderTransform(
    transform: ReaderZoomState, geometry: () -> ReaderCanvasGestureGeometry,
) {
    awaitFirstDown(requireUnconsumed = false)
    transform.doubleTapAnimJob?.cancel()
    var gestureZooming = false
    val touchSlop = viewConfiguration.touchSlop
    var accumZoom = 1f
    var accumPanX = 0f
    var accumPanY = 0f

    do {
        val event = awaitPointerEvent()
        val canceled = event.changes.any { it.isConsumed }
        if (!canceled) {
            val activePointers = event.changes.count { it.pressed }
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
                val nextZoom = ReaderGeometry.clampZoom(transform.zoom * zoomChange)
                val limit = config.limit(transform.viewportSize, nextZoom)
                val atBase = nextZoom <= ReaderGeometry.MIN_ZOOM + 0.005f
                val reset = atBase && (!config.singlePage || (limit.maxX <= 1f && limit.maxY <= 1f))
                val nextPan = if (reset) PanOffset.ZERO else ReaderGeometry.clampPan(
                    PanOffset(transform.pan.x + panChange.x, transform.pan.y + panChange.y), limit,
                )
                transform.zoom = nextZoom
                transform.pan = nextPan
                event.changes.forEach { change ->
                    if (change.positionChanged()) change.consume()
                }
            }
        }
    } while (!canceled && event.changes.any { it.pressed })
}
