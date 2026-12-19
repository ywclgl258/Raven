package com.raven.app.feature.player

import android.os.SystemClock
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import com.raven.app.core.designsystem.state.shouldTreatScrubberGestureAsSeek
import com.raven.app.core.designsystem.theme.RavenFeedbackController
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import kotlin.math.hypot

/** Geometry and timing constants of the initial gesture classification window. */
internal class PlayerGestureBounds(
    val widthPx: Float,
    val heightPx: Float,
    val touchSlop: Float,
    val longPressTimeout: Long,
    val density: Float,
)

/** Per-gesture pointers shared by the classifier and every later gesture phase. */
internal class PlayerGestureTrack(
    val input: State<PlayerGestureInput>,
    val drag: PlayerDragSession,
    val down: PointerInputChange,
    val downPos: Offset,
    val downTime: Long,
    val tapMemory: PlayerTapMemory,
    val feedback: RavenFeedbackController,
)

internal suspend fun AwaitPointerEventScope.classifyPlayerGesture(
    track: PlayerGestureTrack,
    bounds: PlayerGestureBounds,
) {
    // Phase 1: classify tap vs long-press vs horizontal/vertical drag
    while (!track.drag.pointerReleased && track.drag.dragMode == ActiveDragMode.NONE && !track.drag.longPressTriggered) {
        val elapsed = (SystemClock.uptimeMillis() - track.downTime).coerceAtLeast(0L)
        val remaining = bounds.longPressTimeout - elapsed
        if (remaining <= 0L) {
            markLongPress(track)
            break
        }
        val event = withTimeoutOrNull(remaining) {
            awaitPointerEvent(PointerEventPass.Main)
        }
        if (event == null) {
            markLongPress(track)
            break
        }
        if (event.changes.count { it.pressed } >= 2) {
            track.drag.gestureCancelled = true
            break
        }
        val change = event.changes.firstOrNull { it.id == track.down.id }
        if (change == null) {
            track.drag.gestureCancelled = true
            break
        }
        if (change.isConsumed) {
            track.drag.gestureCancelled = true
            break
        }
        track.drag.longPressAnchor = change.position
        if (!change.pressed || change.changedToUpIgnoreConsumed()) {
            track.drag.pointerReleased = true
            break
        }

        val dx = change.position.x - track.downPos.x
        val dy = change.position.y - track.downPos.y
        if (hypot(dx, dy) > bounds.touchSlop) {
            clearPendingSingleTap(track.tapMemory)
            track.drag.dragMode = dragModeFor(track, dx, dy, bounds)
            if (track.drag.dragMode != ActiveDragMode.NONE) {
                track.feedback.perform(RavenFeedbackEffect.TAP)
                change.consume()
            } else {
                track.drag.gestureCancelled = true
                break
            }
        }
    }
}

private fun markLongPress(track: PlayerGestureTrack) {
    clearPendingSingleTap(track.tapMemory)
    track.drag.longPressTriggered = true
}

private fun clearPendingSingleTap(tapMemory: PlayerTapMemory) {
    tapMemory.pendingSingleTapJob?.cancel()
    tapMemory.pendingSingleTapJob = null
    tapMemory.lastTapTimeMs = 0L
    tapMemory.lastSkipZone = null
}

private fun dragModeFor(
    track: PlayerGestureTrack,
    dx: Float,
    dy: Float,
    bounds: PlayerGestureBounds,
): ActiveDragMode = when {
    shouldTreatScrubberGestureAsSeek(dx / bounds.density, dy / bounds.density) ->
        startHorizontalSeek(track, dx, bounds.widthPx)
    track.downPos.x < bounds.widthPx * 0.5f -> startBrightnessDrag(track, dy, bounds.heightPx)
    else -> startVolumeDrag(track, dy, bounds.heightPx)
}

private fun startHorizontalSeek(track: PlayerGestureTrack, dx: Float, widthPx: Float): ActiveDragMode {
    val state = track.input.value.state
    val drag = track.drag
    if (state.durationMs <= 0L) return ActiveDragMode.NONE
    drag.seekStartMs = state.currentPositionMsProvider()
    drag.seekVelocityTracker.reset()
    drag.seekVelocityTracker.addSample(track.downPos.x, track.downTime)
    drag.cumulativeDeltaX = dx
    drag.lastSeekTargetMs = computeHorizontalSeekTargetMs(
        startPositionMs = drag.seekStartMs,
        durationMs = state.durationMs,
        deltaX = drag.cumulativeDeltaX,
        surfaceWidthPx = widthPx,
        sensitivitySeconds = state.sensitivitySeconds,
    )
    drag.seekBoundaryEdge = when {
        drag.lastSeekTargetMs <= 0L -> -1
        drag.lastSeekTargetMs >= state.durationMs -> 1
        else -> 0
    }
    track.input.value.drags.onSeekDragPreview(drag.lastSeekTargetMs, drag.lastSeekTargetMs - drag.seekStartMs)
    return ActiveDragMode.HORIZONTAL_SEEK
}

private fun startBrightnessDrag(track: PlayerGestureTrack, dy: Float, heightPx: Float): ActiveDragMode {
    val drag = track.drag
    drag.verticalStartRatio = track.input.value.state.currentBrightnessProvider()
    drag.cumulativeDeltaY = dy
    val next = computeVerticalRatio(
        startRatio = drag.verticalStartRatio,
        deltaY = drag.cumulativeDeltaY,
        surfaceHeightPx = heightPx,
        minRatio = 0.01f,
        maxRatio = 1f,
    )
    drag.verticalBoundaryEdge = when {
        next <= 0.01f -> -1
        next >= 1f -> 1
        else -> 0
    }
    track.input.value.drags.onBrightnessChange(next)
    return ActiveDragMode.LEFT_BRIGHTNESS
}

private fun startVolumeDrag(track: PlayerGestureTrack, dy: Float, heightPx: Float): ActiveDragMode {
    val drag = track.drag
    drag.verticalStartRatio = track.input.value.state.currentVolumeRatioProvider()
    drag.cumulativeDeltaY = dy
    val next = computeVerticalRatio(
        startRatio = drag.verticalStartRatio,
        deltaY = drag.cumulativeDeltaY,
        surfaceHeightPx = heightPx,
        minRatio = 0f,
        maxRatio = 1f,
    )
    drag.verticalBoundaryEdge = when {
        next <= 0f -> -1
        next >= 1f -> 1
        else -> 0
    }
    track.input.value.drags.onVolumeChange(next)
    return ActiveDragMode.RIGHT_VOLUME
}
