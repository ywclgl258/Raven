package com.raven.app.feature.player

import androidx.compose.runtime.State
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange

internal suspend fun AwaitPointerEventScope.trackPlayerDrag(
    input: State<PlayerGestureInput>,
    drag: PlayerDragSession,
    down: PointerInputChange,
    widthPx: Float,
    heightPx: Float,
) {
    try {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            if (event.changes.count { it.pressed } >= 2) {
                drag.gestureCancelled = true
                break
            }
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null || change.isConsumed) {
                drag.gestureCancelled = true
                break
            }
            if (!change.pressed || change.changedToUpIgnoreConsumed()) {
                change.consume()
                break
            }
            val step = change.positionChange()
            change.consume()
            when (drag.dragMode) {
                ActiveDragMode.HORIZONTAL_SEEK -> {
                    drag.cumulativeDeltaX += step.x
                    drag.lastSeekTargetMs = computeHorizontalSeekTargetMs(
                        startPositionMs = drag.seekStartMs,
                        durationMs = input.value.state.durationMs,
                        deltaX = drag.cumulativeDeltaX,
                        surfaceWidthPx = widthPx,
                        sensitivitySeconds = input.value.state.sensitivitySeconds,
                    )
                    input.value.drags.onSeekDragPreview(drag.lastSeekTargetMs, drag.lastSeekTargetMs - drag.seekStartMs)
                }
                ActiveDragMode.LEFT_BRIGHTNESS -> {
                    drag.cumulativeDeltaY += step.y
                    val next = computeVerticalRatio(
                        startRatio = drag.verticalStartRatio,
                        deltaY = drag.cumulativeDeltaY,
                        surfaceHeightPx = heightPx,
                        minRatio = 0.01f,
                        maxRatio = 1f,
                    )
                    input.value.drags.onBrightnessChange(next)
                }
                ActiveDragMode.RIGHT_VOLUME -> {
                    drag.cumulativeDeltaY += step.y
                    val next = computeVerticalRatio(
                        startRatio = drag.verticalStartRatio,
                        deltaY = drag.cumulativeDeltaY,
                        surfaceHeightPx = heightPx,
                        minRatio = 0f,
                        maxRatio = 1f,
                    )
                    input.value.drags.onVolumeChange(next)
                }
                ActiveDragMode.NONE -> Unit
            }
        }
    } finally {
        when (drag.dragMode) {
            ActiveDragMode.HORIZONTAL_SEEK -> {
                if (drag.gestureCancelled) {
                    input.value.drags.onSeekDragCancel()
                } else {
                    input.value.drags.onSeekDragCommit(drag.lastSeekTargetMs)
                }
            }
            ActiveDragMode.LEFT_BRIGHTNESS,
            ActiveDragMode.RIGHT_VOLUME,
            -> input.value.drags.onVerticalDragEnd()
            ActiveDragMode.NONE -> Unit
        }
    }
}
