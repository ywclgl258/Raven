package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlin.math.abs

internal val SliderTouchHeight = 48.dp
internal val SliderRestTrackHeight = 4.dp
internal val SliderDragTrackHeight = 5.5.dp
internal val SliderRestThumbRadius = 8.5.dp
internal val SliderDragThumbRadius = 11.dp
internal val SliderThumbHaloRadius = 17.dp
internal val SliderHorizontalPad = 11.dp

/**
 * Cinema-grade precision slider in Dark Obsidian × Netflix Cinema style.
 *
 * - Recessed obsidian groove track with `0.5dp` hairline framing.
 * - Raven Crimson luminous gradient active beam with subtle glow aura and discrete micro-ticks.
 * - Optical ring thumb that spring-expands with a crimson halo on touch/drag.
 * - Emits [PressInteraction] and [DragInteraction] (including [DragInteraction.Cancel] on abort)
 *   to [interactionSource] so scrubbing overlays (such as ReaderControls) cancel cleanly.
 * - Enforces `>= 48dp` touch height, RTL direction, keyboard arrow stepping, and TalkBack
 *   [progressSemantics] + [setProgress].
 */
@Suppress("LongParameterList")
@Composable
fun RavenSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    activeTrackColor: Color = LocalRavenColors.current.crimson,
    inactiveTrackColor: Color = LocalRavenColors.current.surface3,
    thumbColor: Color = LocalRavenColors.current.inkPrimary,
    showValueBubble: Boolean = false,
    valueBubbleFormatter: ((Float) -> String)? = null,
) {
    val ui = rememberSliderUiState(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        valueRange = valueRange,
        steps = steps,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = interactionSource,
        activeTrackColor = activeTrackColor,
        inactiveTrackColor = inactiveTrackColor,
        thumbColor = thumbColor,
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(SliderTouchHeight)
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .ravenSliderKeyboardStepping(enabled, ui.isRtl, ui.currentValueState, ui.currentValueRangeState, ui.currentStepsState, ui.keyboardCommitState)
            .ravenSliderGestures(enabled, interactionSource, ui.isRtl, ui.onInteractingChange, ui.dispatchFractionState, ui.currentOnValueChangeFinishedState)
            .progressSemantics(ui.clampedValue, valueRange, steps)
            .semantics(mergeDescendants = true) {
                if (!enabled) disabled()
                setProgress { target ->
                    if (!enabled) return@setProgress false
                    val snapped = sliderValueFromFraction(normalizeSliderValue(target, valueRange), valueRange, steps)
                    if (snapped == ui.clampedValue) false else {
                        onValueChange(snapped)
                        onValueChangeFinished?.invoke()
                        true
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (showValueBubble && ui.activeInteraction) {
            SliderValueBubbleOverlay(
                clampedValue = ui.clampedValue,
                normalizedFraction = ui.normalizedFraction,
                isRtl = ui.isRtl,
                valueBubbleFormatter = valueBubbleFormatter,
                trackWidthPx = constraints.maxWidth.toFloat(),
            )
        }
        SliderTrackCanvas(ui = ui, enabled = enabled)
    }
}

private data class SliderUiState(
    val normalizedFraction: Float,
    val clampedValue: Float,
    val activeInteraction: Boolean,
    val isFocused: Boolean,
    val tickFractions: List<Float>,
    val dragEmphasisState: State<Float>,
    val isAnimatingState: State<Boolean>,
    val isRtl: Boolean,
    val dispatchFractionState: State<(Float) -> Unit>,
    val currentOnValueChangeFinishedState: State<(() -> Unit)?>,
    val currentValueState: State<Float>,
    val currentValueRangeState: State<ClosedFloatingPointRange<Float>>,
    val currentStepsState: State<Int>,
    val keyboardCommitState: State<(Float) -> Unit>,
    val drawPalette: SliderDrawColors,
    val onInteractingChange: (Boolean) -> Unit,
)

@Composable
private fun rememberSliderUiState(
    value: Float,
    onValueChange: (Float) -> Unit,
    enabled: Boolean,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
    interactionSource: MutableInteractionSource,
    activeTrackColor: Color,
    inactiveTrackColor: Color,
    thumbColor: Color,
): SliderUiState {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val currentValueState = rememberUpdatedState(value)
    val currentOnValueChangeState = rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinishedState = rememberUpdatedState(onValueChangeFinished)
    val currentValueRangeState = rememberUpdatedState(valueRange)
    val currentStepsState = rememberUpdatedState(steps)

    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    var localInteracting by remember { mutableStateOf(false) }
    val activeInteraction = enabled && (isPressed || isDragged || localInteracting)

    val clampedValue = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val normalizedFraction = normalizeSliderValue(clampedValue, valueRange)
    val tickFractions = remember(steps) { computeSliderTickFractions(steps) }
    var lastHapticStep by remember(steps, valueRange) {
        mutableIntStateOf(sliderStepIndex(normalizedFraction, steps))
    }

    val dragEmphasisTarget = if (activeInteraction) 1f else 0f
    val dragEmphasisState = animateFloatAsState(
        targetValue = dragEmphasisTarget,
        animationSpec = if (motionReduced) snap() else RavenMotion.responsiveSpringSpec(),
        label = "ravenSliderDragEmphasis",
    )
    val isAnimatingState = remember(motionReduced, activeInteraction, dragEmphasisTarget, dragEmphasisState) {
        derivedStateOf {
            !motionReduced && (activeInteraction || abs(dragEmphasisState.value - dragEmphasisTarget) > 0.002f)
        }
    }

    val dispatchFractionState = rememberUpdatedState<(Float) -> Unit> { rawFraction ->
        val currentSteps = currentStepsState.value
        val snappedFraction = snapSliderFraction(rawFraction, currentSteps)
        val stepIdx = sliderStepIndex(snappedFraction, currentSteps)
        if (currentSteps > 0 && stepIdx != lastHapticStep) {
            lastHapticStep = stepIdx
            feedback.perform(RavenFeedbackEffect.TAB_SWITCH, hapticOnly = true)
        }
        currentOnValueChangeState.value(sliderValueFromFraction(snappedFraction, currentValueRangeState.value, currentSteps))
    }
    val keyboardCommitState = rememberUpdatedState<(Float) -> Unit> { next ->
        feedback.perform(RavenFeedbackEffect.TAB_SWITCH, hapticOnly = true)
        currentOnValueChangeState.value(next)
        currentOnValueChangeFinishedState.value?.invoke()
    }
    val drawPalette = SliderDrawColors(colors, activeTrackColor, inactiveTrackColor, thumbColor)

    return SliderUiState(
        normalizedFraction, clampedValue, activeInteraction, isFocused, tickFractions,
        dragEmphasisState, isAnimatingState, isRtl, dispatchFractionState,
        currentOnValueChangeFinishedState, currentValueState, currentValueRangeState,
        currentStepsState, keyboardCommitState, drawPalette,
        onInteractingChange = { localInteracting = it },
    )
}

@Composable
private fun SliderTrackCanvas(ui: SliderUiState, enabled: Boolean) {
    val reduceTransparency = LocalReduceTransparency.current
    Canvas(modifier = Modifier.fillMaxWidth().height(SliderTouchHeight).ravenMotionFrameRate(active = ui.isAnimatingState.value)) {
        val emphasis = ui.dragEmphasisState.value.coerceIn(0f, 1f)
        val layout = computeSliderTrackLayout(
            size.width, size.height, SliderHorizontalPad.toPx(),
            lerpSlider(SliderRestTrackHeight.toPx(), SliderDragTrackHeight.toPx(), emphasis),
            ui.normalizedFraction, enabled, ui.isRtl,
        )
        drawRavenSliderTrack(layout, ui.drawPalette, ui.normalizedFraction, emphasis, ui.tickFractions, enabled, ui.isRtl, reduceTransparency)
        drawRavenSliderThumb(layout, ui.drawPalette, emphasis, enabled, ui.isFocused, reduceTransparency)
    }
}
