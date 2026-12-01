package com.raven.app.feature.player

import androidx.compose.runtime.State
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import com.raven.app.core.designsystem.theme.RavenFeedbackController
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import kotlin.math.abs

internal suspend fun AwaitPointerEventScope.trackPlayerLongPress(
    input: State<PlayerGestureInput>,
    drag: PlayerDragSession,
    down: PointerInputChange,
    lockUpDragPx: Float,
    speedStepDragPx: Float,
    haptic: HapticFeedback,
    feedback: RavenFeedbackController,
) {
    var lockedByUpDrag = false
    val baseSpeed = input.value.longPressBaseSpeed
    var currentSteppedSpeed = baseSpeed
    input.value.onLongPressStart()
    try {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val primary = event.changes.firstOrNull { it.id == down.id }
            if (primary != null && primary.pressed) {
                val lpDx = primary.position.x - drag.longPressAnchor.x
                val lpDy = primary.position.y - drag.longPressAnchor.y
                if (!lockedByUpDrag && shouldLockLongPressSpeed(lpDy, lockUpDragPx)) {
                    lockedByUpDrag = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    feedback.perform(RavenFeedbackEffect.TOGGLE_ON)
                    input.value.onLongPressLock()
                }
                val nextSpeed = resolveLongPressSpeedStep(
                    baseSpeed = baseSpeed,
                    deltaX = lpDx,
                    stepWidthPx = speedStepDragPx,
                )
                if (abs(nextSpeed - currentSteppedSpeed) > 0.01f) {
                    currentSteppedSpeed = nextSpeed
                    feedback.perform(RavenFeedbackEffect.TAP)
                    input.value.onLongPressSpeedChange(nextSpeed)
                }
            }
            val anyPressed = event.changes.any { it.pressed }
            event.changes.forEach { it.consume() }
            if (!anyPressed) break
        }
    } finally {
        if (!lockedByUpDrag) {
            input.value.onLongPressEnd()
        }
    }
}
