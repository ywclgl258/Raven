package com.raven.app.feature.player

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import com.raven.app.core.designsystem.theme.RavenFeedbackController
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect

internal suspend fun AwaitPointerEventScope.trackPlayerDrag(
    input: State<PlayerGestureInput>,
    drag: PlayerDragSession,
    down: PointerInputChange,
    widthPx: Float,
    heightPx: Float,
    feedback: RavenFeedbackController,
) {
    try {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = resolveDragChange(event.changes, down, drag) ?: break
            if (!change.pressed || change.changedToUpIgnoreConsumed()) {
                change.consume()
                break
            }
            val step = change.positionChange()
            change.consume()
            applyDragStep(input, drag, step, widthPx, heightPx, feedback)
        }
    } finally {
        finishPlayerDrag(input, drag)
    }
}

/**
 * Picks the tracked pointer change and flags a cancelled gesture on multi-touch, a missing
 * pointer or an already-consumed change. Returns null when the loop must stop.
 */
private fun resolveDragChange(
    changes: List<PointerInputChange>,
    down: PointerInputChange,
    drag: PlayerDragSession,
): PointerInputChange? {
    if (changes.count { it.pressed } >= 2) {
        drag.gestureCancelled = true
        return null
    }
    val change = changes.firstOrNull { it.id == down.id } ?: run {
        drag.gestureCancelled = true
        return null
    }
    if (change.isConsumed) {
        drag.gestureCancelled = true
        return null
    }
    return change
}

private fun applyDragStep(
    input: State<PlayerGestureInput>,
    drag: PlayerDragSession,
    step: Offset,
    widthPx: Float,
    heightPx: Float,
    feedback: RavenFeedbackController,
) {
    when (drag.dragMode) {
        ActiveDragMode.HORIZONTAL_SEEK -> applySeekStep(input, drag, step.x, widthPx, feedback)
        ActiveDragMode.LEFT_BRIGHTNESS -> applyVerticalStep(input, drag, step.y, heightPx, feedback, isBrightness = true)
        ActiveDragMode.RIGHT_VOLUME -> applyVerticalStep(input, drag, step.y, heightPx, feedback, isBrightness = false)
        ActiveDragMode.NONE -> Unit
    }
}

private fun applySeekStep(
    input: State<PlayerGestureInput>,
    drag: PlayerDragSession,
    deltaX: Float,
    widthPx: Float,
    feedback: RavenFeedbackController,
) {
    val dur = input.value.state.durationMs
    drag.cumulativeDeltaX += deltaX
    drag.lastSeekTargetMs = computeHorizontalSeekTargetMs(
        startPositionMs = drag.seekStartMs,
        durationMs = dur,
        deltaX = drag.cumulativeDeltaX,
        surfaceWidthPx = widthPx,
        sensitivitySeconds = input.value.state.sensitivitySeconds,
    )
    val edge = when {
        drag.lastSeekTargetMs <= 0L -> -1
        dur > 0L && drag.lastSeekTargetMs >= dur -> 1
        else -> 0
    }
    if (edge != 0 && edge != drag.seekBoundaryEdge) {
        feedback.perform(RavenFeedbackEffect.TAP)
    }
    drag.seekBoundaryEdge = edge
    input.value.drags.onSeekDragPreview(drag.lastSeekTargetMs, drag.lastSeekTargetMs - drag.seekStartMs)
}

private fun applyVerticalStep(
    input: State<PlayerGestureInput>,
    drag: PlayerDragSession,
    deltaY: Float,
    heightPx: Float,
    feedback: RavenFeedbackController,
    isBrightness: Boolean,
) {
    val minRatio = if (isBrightness) 0.01f else 0f
    drag.cumulativeDeltaY += deltaY
    val next = computeVerticalRatio(
        startRatio = drag.verticalStartRatio,
        deltaY = drag.cumulativeDeltaY,
        surfaceHeightPx = heightPx,
        minRatio = minRatio,
        maxRatio = 1f,
    )
    val edge = when {
        next <= minRatio -> -1
        next >= 1f -> 1
        else -> 0
    }
    if (edge != 0 && edge != drag.verticalBoundaryEdge) {
        feedback.perform(RavenFeedbackEffect.TAP)
    }
    drag.verticalBoundaryEdge = edge
    if (isBrightness) {
        input.value.drags.onBrightnessChange(next)
    } else {
        input.value.drags.onVolumeChange(next)
    }
}

private fun finishPlayerDrag(
    input: State<PlayerGestureInput>,
    drag: PlayerDragSession,
) {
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
