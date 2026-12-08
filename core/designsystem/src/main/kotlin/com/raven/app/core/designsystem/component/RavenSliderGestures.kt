package com.raven.app.core.designsystem.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal fun Modifier.ravenSliderGestures(
    enabled: Boolean,
    interactionSource: MutableInteractionSource,
    isRtl: Boolean,
    onInteractingChange: (Boolean) -> Unit,
    dispatchFractionState: State<(Float) -> Unit>,
    onFinishedState: State<(() -> Unit)?>,
): Modifier = if (enabled) {
    pointerInput(interactionSource, isRtl) {
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val padPx = SliderHorizontalPad.toPx()
                val usableWidth = (size.width - padPx * 2f).coerceAtLeast(1f)

                fun fractionForX(x: Float): Float {
                    val raw = ((x - padPx) / usableWidth).coerceIn(0f, 1f)
                    return if (isRtl) 1f - raw else raw
                }

                val press = PressInteraction.Press(down.position)
                onInteractingChange(true)
                launch { interactionSource.emit(press) }

                val slopDrag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                    change.consume()
                }

                if (slopDrag != null) {
                    val started = DragInteraction.Start()
                    launch { interactionSource.emit(started) }
                    dispatchFractionState.value(fractionForX(slopDrag.position.x))

                    val finishedNormally = horizontalDrag(slopDrag.id) { change ->
                        if (change.positionChange().x != 0f) {
                            change.consume()
                            dispatchFractionState.value(fractionForX(change.position.x))
                        }
                    }

                    onInteractingChange(false)
                    if (finishedNormally) {
                        launch {
                            interactionSource.emit(DragInteraction.Stop(started))
                            interactionSource.emit(PressInteraction.Release(press))
                        }
                        onFinishedState.value?.invoke()
                    } else {
                        launch {
                            interactionSource.emit(DragInteraction.Cancel(started))
                            interactionSource.emit(PressInteraction.Cancel(press))
                        }
                    }
                } else {
                    val lastChange = currentEvent.changes.firstOrNull { it.id == down.id }
                    val wasCleanTap = lastChange != null && !lastChange.pressed && !lastChange.isConsumed
                    onInteractingChange(false)
                    if (wasCleanTap) {
                        dispatchFractionState.value(fractionForX(down.position.x))
                        launch { interactionSource.emit(PressInteraction.Release(press)) }
                        onFinishedState.value?.invoke()
                    } else {
                        launch { interactionSource.emit(PressInteraction.Cancel(press)) }
                    }
                }
            }
        }
    }
} else {
    this
}

internal fun Modifier.ravenSliderKeyboardStepping(
    enabled: Boolean,
    isRtl: Boolean,
    currentValueState: State<Float>,
    valueRangeState: State<ClosedFloatingPointRange<Float>>,
    stepsState: State<Int>,
    onStepCommitState: State<(Float) -> Unit>,
): Modifier = if (enabled) {
    onPreviewKeyEvent { keyEvent ->
        if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val direction = when (keyEvent.key) {
            Key.DirectionRight, Key.DirectionUp -> if (isRtl) -1 else 1
            Key.DirectionLeft, Key.DirectionDown -> if (isRtl) 1 else -1
            else -> 0
        }
        if (direction == 0) {
            false
        } else {
            val current = currentValueState.value
            val next = computeSliderKeyboardStepValue(current, valueRangeState.value, stepsState.value, direction)
            if (next != current) {
                onStepCommitState.value(next)
            }
            true
        }
    }
} else {
    this
}
