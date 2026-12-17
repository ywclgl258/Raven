package com.raven.app.feature.player

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.State
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import com.raven.app.core.designsystem.theme.RavenFeedbackController
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope

internal suspend fun AwaitPointerEventScope.handlePlayerPointer(
    input: State<PlayerGestureInput>,
    edgeDeadZonePx: Float,
    lockUpDragPx: Float,
    speedStepDragPx: Float,
    feedback: RavenFeedbackController,
    tapMemory: PlayerTapMemory,
    scope: CoroutineScope,
) {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (down.isConsumed) return
    val downPos = down.position
    val downTime = down.uptimeMillis
    val touchSlop = viewConfiguration.touchSlop
    val longPressTimeout = viewConfiguration.longPressTimeoutMillis
    val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
    val widthPx = size.width.toFloat().coerceAtLeast(1f)
    val heightPx = size.height.toFloat().coerceAtLeast(1f)

    // Four-edge 24dp dead-zone: yield to Android edge-back & notification shade.
    if (!input.value.state.isLocked && isInEdgeDeadZone(downPos.x, downPos.y, widthPx, heightPx, edgeDeadZonePx)) {
        return
    }

    if (input.value.state.isLocked) {
        var moved = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (hypot(change.position.x - downPos.x, change.position.y - downPos.y) > touchSlop) {
                moved = true
            }
            if (!change.pressed || change.changedToUpIgnoreConsumed()) {
                if (!moved) input.value.taps.onLockedTap()
                break
            }
        }
        return
    }

    val drag = PlayerDragSession(input.value.state.currentPositionMsProvider(), downPos)
    val track = PlayerGestureTrack(
        input = input,
        drag = drag,
        down = down,
        downPos = downPos,
        downTime = downTime,
        tapMemory = tapMemory,
        feedback = feedback,
    )
    classifyPlayerGesture(
        track = track,
        bounds = PlayerGestureBounds(
            widthPx = widthPx,
            heightPx = heightPx,
            touchSlop = touchSlop,
            longPressTimeout = longPressTimeout,
            density = this.density,
        ),
    )

    // Phase 2A: Long press temporary playback speed with upward lock (-56dp) and
    // horizontal 1.5x / 2.0x / 3.0x speed stepping.
    if (drag.longPressTriggered) {
        trackPlayerLongPress(input, drag, down, lockUpDragPx, speedStepDragPx, feedback)
        return
    }

    // Phase 2B: Active drag tracking
    if (drag.dragMode != ActiveDragMode.NONE) {
        trackPlayerDrag(input, drag, down, widthPx, heightPx, feedback)
        return
    }

    // Phase 2C: Single tap vs double tap vs 700ms continuous skip chain
    if (drag.pointerReleased && !drag.gestureCancelled) {
        dispatchPlayerTap(input, downPos, touchSlop, doubleTapTimeout, widthPx, tapMemory, scope)
    }
}
