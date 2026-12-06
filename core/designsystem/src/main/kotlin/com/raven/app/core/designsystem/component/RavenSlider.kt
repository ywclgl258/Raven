package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// -----------------------------------------------------------------------------
// Pure-Kotlin Slider Math Helpers (JVM Unit-Testable)
// -----------------------------------------------------------------------------

/** Normalizes [value] into `0f..1f` within [valueRange], safely handling degenerate or NaN inputs. */
internal fun normalizeSliderValue(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
): Float {
    val start = valueRange.start
    val end = valueRange.endInclusive
    if (!value.isFinite() || !start.isFinite() || !end.isFinite()) return 0f
    val span = end - start
    if (span <= 0f) return 0f
    return ((value - start) / span).coerceIn(0f, 1f)
}

/** Snaps a normalized `0f..1f` slider fraction to `steps + 1` discrete intervals when `steps > 0`. */
internal fun snapSliderFraction(fraction: Float, steps: Int): Float {
    val clamped = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    if (steps <= 0) return clamped
    val segments = steps + 1
    return (clamped * segments).roundToInt().toFloat() / segments.toFloat()
}

/** Converts a normalized slider fraction back to a domain value within [valueRange]. */
internal fun sliderValueFromFraction(
    fraction: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
): Float {
    val start = valueRange.start
    val end = valueRange.endInclusive
    if (!start.isFinite() || !end.isFinite()) return 0f
    if (end <= start) return start
    val snapped = snapSliderFraction(fraction, steps)
    return (start + (end - start) * snapped).coerceIn(start, end)
}

/** Returns step index (`0..steps+1`) for haptic tick detection, or `-1` for continuous sliders. */
internal fun sliderStepIndex(fraction: Float, steps: Int): Int {
    if (steps <= 0) return -1
    val clamped = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    return (clamped * (steps + 1)).roundToInt().coerceIn(0, steps + 1)
}

/** Computes evenly spaced tick fractions along `[0f, 1f]` for discrete sliders (`steps > 0`). */
internal fun computeSliderTickFractions(steps: Int): List<Float> {
    if (steps <= 0) return emptyList()
    val segments = steps + 1
    return List(segments + 1) { index -> index.toFloat() / segments.toFloat() }
}

/** Computes next slider value for keyboard/accessibility step increments (`direction` = `+1` or `-1`). */
internal fun computeSliderKeyboardStepValue(
    currentValue: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    direction: Int,
): Float {
    if (direction == 0) return currentValue.coerceIn(valueRange.start, valueRange.endInclusive)
    val currentFraction = normalizeSliderValue(currentValue, valueRange)
    val deltaFraction = if (steps > 0) {
        1f / (steps + 1).toFloat()
    } else {
        0.05f
    }
    val nextFraction = (currentFraction + deltaFraction * if (direction > 0) 1f else -1f).coerceIn(0f, 1f)
    return sliderValueFromFraction(nextFraction, valueRange, steps)
}

// -----------------------------------------------------------------------------
// RavenSlider
// -----------------------------------------------------------------------------

private val SliderTouchHeight = 48.dp
private val SliderRestTrackHeight = 4.dp
private val SliderDragTrackHeight = 5.5.dp
private val SliderRestThumbRadius = 8.5.dp
private val SliderDragThumbRadius = 11.dp
private val SliderThumbHaloRadius = 17.dp
private val SliderHorizontalPad = 11.dp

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
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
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
    val isAnimating = !motionReduced && (activeInteraction || abs(dragEmphasisState.value - dragEmphasisTarget) > 0.002f)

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

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(SliderTouchHeight)
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .ravenSliderKeyboardStepping(enabled, isRtl, currentValueState, currentValueRangeState, currentStepsState, keyboardCommitState)
            .ravenSliderGestures(enabled, interactionSource, isRtl, { localInteracting = it }, dispatchFractionState, currentOnValueChangeFinishedState)
            .progressSemantics(clampedValue, valueRange, steps)
            .semantics(mergeDescendants = true) {
                if (!enabled) disabled()
                setProgress { target ->
                    if (!enabled) return@setProgress false
                    val snapped = sliderValueFromFraction(normalizeSliderValue(target, valueRange), valueRange, steps)
                    if (snapped == clampedValue) false else {
                        onValueChange(snapped)
                        onValueChangeFinished?.invoke()
                        true
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (showValueBubble && activeInteraction) {
            val visualFraction = if (isRtl) 1f - normalizedFraction else normalizedFraction
            val label = valueBubbleFormatter?.invoke(clampedValue) ?: "${(normalizedFraction * 100f).roundToInt()}%"
            SliderValueBubble(label = label, trackWidthPx = constraints.maxWidth.toFloat(), visualFraction = visualFraction)
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(SliderTouchHeight).ravenMotionFrameRate(active = isAnimating)) {
            val emphasis = dragEmphasisState.value.coerceIn(0f, 1f)
            val layout = computeSliderTrackLayout(
                size.width, size.height, SliderHorizontalPad.toPx(),
                lerpSlider(SliderRestTrackHeight.toPx(), SliderDragTrackHeight.toPx(), emphasis),
                normalizedFraction, enabled, isRtl,
            )
            drawRavenSliderTrack(layout, drawPalette, normalizedFraction, emphasis, tickFractions, enabled, isRtl, reduceTransparency)
            drawRavenSliderThumb(layout, drawPalette, emphasis, enabled, isFocused, reduceTransparency)
        }
    }
}

@Composable
private fun SliderValueBubble(label: String, trackWidthPx: Float, visualFraction: Float) {
    val colors = LocalRavenColors.current
    val density = LocalDensity.current
    val padPx = with(density) { SliderHorizontalPad.toPx() }
    val usable = (trackWidthPx - padPx * 2f).coerceAtLeast(1f)
    val thumbX = (padPx + usable * visualFraction).roundToInt()
    val yOffsetPx = with(density) { -30.dp.roundToPx() }
    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset((thumbX - with(density) { 22.dp.roundToPx() }).coerceAtLeast(0), yOffsetPx),
        properties = PopupProperties(focusable = false),
    ) {
        Box(
            modifier = Modifier
                .clip(RavenShapes.PillShape)
                .background(colors.surface3)
                .border(0.5.dp, colors.rimHighlight, RavenShapes.PillShape)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = label, style = MaterialTheme.typography.bodySmall.tabular(), color = colors.inkPrimary, maxLines = 1)
        }
    }
}

private data class SliderDrawColors(
    val colors: RavenExtendedColors,
    val activeTrack: Color,
    val inactiveTrack: Color,
    val thumb: Color,
)

private data class SliderTrackLayout(
    val trackStart: Float,
    val trackEnd: Float,
    val trackWidth: Float,
    val centerY: Float,
    val thumbX: Float,
    val trackHeight: Float,
    val disabledAlpha: Float,
)

private fun computeSliderTrackLayout(
    widthPx: Float,
    heightPx: Float,
    padPx: Float,
    trackHeightPx: Float,
    normalizedFraction: Float,
    enabled: Boolean,
    isRtl: Boolean,
): SliderTrackLayout {
    val trackStart = padPx
    val trackEnd = (widthPx - padPx).coerceAtLeast(trackStart + 1f)
    val trackWidth = trackEnd - trackStart
    val visualFraction = if (isRtl) 1f - normalizedFraction else normalizedFraction
    return SliderTrackLayout(
        trackStart = trackStart,
        trackEnd = trackEnd,
        trackWidth = trackWidth,
        centerY = heightPx * 0.5f,
        thumbX = trackStart + trackWidth * visualFraction,
        trackHeight = trackHeightPx,
        disabledAlpha = if (enabled) 1f else 0.42f,
    )
}

private fun Modifier.ravenSliderGestures(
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

private fun Modifier.ravenSliderKeyboardStepping(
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

private fun DrawScope.drawRavenSliderTrack(
    layout: SliderTrackLayout,
    palette: SliderDrawColors,
    normalizedFraction: Float,
    emphasis: Float,
    tickFractions: List<Float>,
    enabled: Boolean,
    isRtl: Boolean,
    reduceTransparency: Boolean,
) {
    val trackTop = layout.centerY - layout.trackHeight * 0.5f
    val trackCorner = CornerRadius(layout.trackHeight * 0.5f, layout.trackHeight * 0.5f)
    val activeLeft = if (isRtl) layout.thumbX else layout.trackStart
    val activeRight = if (isRtl) layout.trackEnd else layout.thumbX
    val activeWidth = (activeRight - activeLeft).coerceAtLeast(0f)

    // 1. Recessed obsidian inactive track groove
    drawRoundRect(
        color = palette.inactiveTrack.copy(alpha = layout.disabledAlpha),
        topLeft = Offset(layout.trackStart, trackTop),
        size = Size(layout.trackWidth, layout.trackHeight),
        cornerRadius = trackCorner,
    )
    if (!reduceTransparency) {
        drawRoundRect(
            color = palette.colors.hairline.copy(alpha = 0.08f * layout.disabledAlpha),
            topLeft = Offset(layout.trackStart, trackTop),
            size = Size(layout.trackWidth, layout.trackHeight),
            cornerRadius = trackCorner,
            style = Stroke(width = 0.5.dp.toPx()),
        )
    }

    // 2. Cinema Crimson luminous active beam + soft aura
    if (activeWidth > 0.5f) {
        val activeStartColor = palette.activeTrack.copy(alpha = 0.78f * layout.disabledAlpha)
        val activeEndColor = palette.activeTrack.copy(alpha = layout.disabledAlpha)
        val gradientColors = if (isRtl) {
            listOf(activeEndColor, activeStartColor)
        } else {
            listOf(activeStartColor, activeEndColor)
        }
        if (!reduceTransparency && enabled) {
            val glowHeight = layout.trackHeight + 4.dp.toPx() * (0.45f + 0.55f * emphasis)
            drawRoundRect(
                color = palette.activeTrack.copy(alpha = 0.16f + 0.10f * emphasis),
                topLeft = Offset(activeLeft, layout.centerY - glowHeight * 0.5f),
                size = Size(activeWidth, glowHeight),
                cornerRadius = CornerRadius(glowHeight * 0.5f, glowHeight * 0.5f),
            )
        }
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = gradientColors,
                startX = activeLeft,
                endX = activeRight,
            ),
            topLeft = Offset(activeLeft, trackTop),
            size = Size(activeWidth, layout.trackHeight),
            cornerRadius = trackCorner,
        )
    }

    // 3. Discrete tick micro-dots when steps > 0
    if (tickFractions.isNotEmpty()) {
        val tickRadius = 1.35.dp.toPx()
        val thumbExclusionPx = SliderRestThumbRadius.toPx() + 2.dp.toPx()
        for (tick in tickFractions) {
            val tickVisual = if (isRtl) 1f - tick else tick
            val tickX = layout.trackStart + layout.trackWidth * tickVisual
            if (abs(tickX - layout.thumbX) < thumbExclusionPx) continue
            val isTickActive = tick <= normalizedFraction + 0.0005f
            drawCircle(
                color = if (isTickActive) {
                    palette.colors.inkPrimary.copy(alpha = 0.72f * layout.disabledAlpha)
                } else {
                    palette.colors.controlStroke.copy(alpha = layout.disabledAlpha)
                },
                radius = tickRadius,
                center = Offset(tickX, layout.centerY),
            )
        }
    }
}

private fun DrawScope.drawRavenSliderThumb(
    layout: SliderTrackLayout,
    palette: SliderDrawColors,
    emphasis: Float,
    enabled: Boolean,
    isFocused: Boolean,
    reduceTransparency: Boolean,
) {
    val thumbCenter = Offset(layout.thumbX, layout.centerY)
    val thumbRadius = lerpSlider(SliderRestThumbRadius.toPx(), SliderDragThumbRadius.toPx(), emphasis)

    if (!reduceTransparency && enabled && (emphasis > 0.02f || isFocused)) {
        val haloFactor = maxOf(emphasis, if (isFocused) 0.7f else 0f)
        val haloRadius = lerpSlider(thumbRadius * 1.2f, SliderThumbHaloRadius.toPx(), haloFactor)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.activeTrack.copy(alpha = 0.34f * haloFactor),
                    palette.activeTrack.copy(alpha = 0.10f * haloFactor),
                    Color.Transparent,
                ),
                center = thumbCenter,
                radius = haloRadius,
            ),
            radius = haloRadius,
            center = thumbCenter,
        )
    }

    if (enabled) {
        drawCircle(
            color = palette.colors.canvas.copy(alpha = 0.45f),
            radius = thumbRadius + 0.75.dp.toPx(),
            center = Offset(layout.thumbX, layout.centerY + 1.dp.toPx()),
        )
    }

    val resolvedThumbFill = if (enabled) palette.thumb else palette.colors.inkTertiary.copy(alpha = 0.65f)
    drawCircle(
        color = resolvedThumbFill,
        radius = thumbRadius,
        center = thumbCenter,
    )

    val bezelColor = when {
        !enabled -> palette.colors.outlineSubtle
        emphasis > 0.05f || isFocused -> palette.activeTrack.copy(alpha = 0.65f + 0.35f * emphasis)
        else -> palette.colors.canvas.copy(alpha = 0.28f)
    }
    drawCircle(
        color = bezelColor,
        radius = thumbRadius - 0.75.dp.toPx(),
        center = thumbCenter,
        style = Stroke(width = (1.dp + 0.75.dp * emphasis).toPx()),
    )

    val coreRadius = lerpSlider(2.2.dp.toPx(), 3.2.dp.toPx(), emphasis)
    drawCircle(
        color = palette.activeTrack.copy(alpha = if (enabled) 0.92f else 0.45f),
        radius = coreRadius,
        center = thumbCenter,
    )
}

private fun lerpSlider(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction
