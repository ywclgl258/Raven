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

internal suspend fun AwaitPointerEventScope.classifyPlayerGesture(
    input: State<PlayerGestureInput>,
    drag: PlayerDragSession,
    down: PointerInputChange,
    downPos: Offset,
    downTime: Long,
    touchSlop: Float,
    longPressTimeout: Long,
    widthPx: Float,
    heightPx: Float,
    tapMemory: PlayerTapMemory,
    feedback: RavenFeedbackController,
) {
    // Phase 1: classify tap vs long-press vs horizontal/vertical drag
    while (!drag.pointerReleased && drag.dragMode == ActiveDragMode.NONE && !drag.longPressTriggered) {
        val elapsed = (SystemClock.uptimeMillis() - downTime).coerceAtLeast(0L)
        val remaining = longPressTimeout - elapsed
        if (remaining <= 0L) {
            tapMemory.pendingSingleTapJob?.cancel()
            tapMemory.pendingSingleTapJob = null
            tapMemory.lastTapTimeMs = 0L
            tapMemory.lastSkipZone = null
            drag.longPressTriggered = true
            break
        }
        val event = withTimeoutOrNull(remaining) {
            awaitPointerEvent(PointerEventPass.Main)
        }
        if (event == null) {
            tapMemory.pendingSingleTapJob?.cancel()
            tapMemory.pendingSingleTapJob = null
            tapMemory.lastTapTimeMs = 0L
            tapMemory.lastSkipZone = null
            drag.longPressTriggered = true
            break
        }
        if (event.changes.count { it.pressed } >= 2) {
            drag.gestureCancelled = true
            break
        }
        val change = event.changes.firstOrNull { it.id == down.id }
        if (change == null) {
            drag.gestureCancelled = true
            break
        }
        if (change.isConsumed) {
            drag.gestureCancelled = true
            break
        }
        drag.longPressAnchor = change.position
        if (!change.pressed || change.changedToUpIgnoreConsumed()) {
            drag.pointerReleased = true
            break
        }

        val dx = change.position.x - downPos.x
        val dy = change.position.y - downPos.y
        if (hypot(dx, dy) > touchSlop) {
            tapMemory.pendingSingleTapJob?.cancel()
            tapMemory.pendingSingleTapJob = null
            tapMemory.lastTapTimeMs = 0L
            tapMemory.lastSkipZone = null
            drag.dragMode = when {
                shouldTreatScrubberGestureAsSeek(dx.toDp().value, dy.toDp().value) -> {
                    if (input.value.state.durationMs > 0L) {
                        drag.seekStartMs = input.value.state.currentPositionMsProvider()
                        drag.cumulativeDeltaX = dx
                        drag.lastSeekTargetMs = computeHorizontalSeekTargetMs(
                            startPositionMs = drag.seekStartMs,
                            durationMs = input.value.state.durationMs,
                            deltaX = drag.cumulativeDeltaX,
                            surfaceWidthPx = widthPx,
                            sensitivitySeconds = input.value.state.sensitivitySeconds,
                        )
                        drag.seekBoundaryEdge = when {
                            drag.lastSeekTargetMs <= 0L -> -1
                            drag.lastSeekTargetMs >= input.value.state.durationMs -> 1
                            else -> 0
                        }
                        input.value.drags.onSeekDragPreview(drag.lastSeekTargetMs, drag.lastSeekTargetMs - drag.seekStartMs)
                        ActiveDragMode.HORIZONTAL_SEEK
                    } else {
                        ActiveDragMode.NONE
                    }
                }
                downPos.x < widthPx * 0.5f -> {
                    drag.verticalStartRatio = input.value.state.currentBrightnessProvider()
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
                    input.value.drags.onBrightnessChange(next)
                    ActiveDragMode.LEFT_BRIGHTNESS
                }
                else -> {
                    drag.verticalStartRatio = input.value.state.currentVolumeRatioProvider()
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
                    input.value.drags.onVolumeChange(next)
                    ActiveDragMode.RIGHT_VOLUME
                }
            }
            if (drag.dragMode != ActiveDragMode.NONE) {
                feedback.perform(RavenFeedbackEffect.TAP)
                change.consume()
            } else {
                drag.gestureCancelled = true
                break
            }
        }
    }
}
