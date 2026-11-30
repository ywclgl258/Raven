package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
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
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val currentValueRange by rememberUpdatedState(valueRange)
    val currentSteps by rememberUpdatedState(steps)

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
    val isAnimating = !motionReduced && (
        activeInteraction || abs(dragEmphasisState.value - dragEmphasisTarget) > 0.002f
        )

    fun dispatchPositionFraction(rawFraction: Float) {
        val snappedFraction = snapSliderFraction(rawFraction, currentSteps)
        val stepIdx = sliderStepIndex(snappedFraction, currentSteps)
        if (currentSteps > 0 && stepIdx != lastHapticStep) {
            lastHapticStep = stepIdx
            feedback.perform(RavenFeedbackEffect.TAB_SWITCH, hapticOnly = true)
        }
        val nextValue = sliderValueFromFraction(snappedFraction, currentValueRange, currentSteps)
        currentOnValueChange(nextValue)
    }

    val gestureModifier = if (enabled) {
        Modifier.pointerInput(interactionSource, isRtl) {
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
                    localInteracting = true
                    launch { interactionSource.emit(press) }

                    var dragStart: DragInteraction.Start? = null
                    val slopDrag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                        change.consume()
                    }

                    if (slopDrag != null) {
                        val started = DragInteraction.Start()
                        dragStart = started
                        launch { interactionSource.emit(started) }
                        dispatchPositionFraction(fractionForX(slopDrag.position.x))

                        val finishedNormally = horizontalDrag(slopDrag.id) { change ->
                            if (change.positionChange().x != 0f) {
                                change.consume()
                                dispatchPositionFraction(fractionForX(change.position.x))
                            }
                        }

                        localInteracting = false
                        if (finishedNormally) {
                            launch {
                                interactionSource.emit(DragInteraction.Stop(started))
                                interactionSource.emit(PressInteraction.Release(press))
                            }
                            currentOnValueChangeFinished?.invoke()
                        } else {
                            launch {
                                interactionSource.emit(DragInteraction.Cancel(started))
                                interactionSource.emit(PressInteraction.Cancel(press))
                            }
                        }
                    } else {
                        val lastChange = currentEvent.changes.firstOrNull { it.id == down.id }
                        val wasCleanTap = lastChange != null && !lastChange.pressed && !lastChange.isConsumed
                        localInteracting = false
                        if (wasCleanTap) {
                            dispatchPositionFraction(fractionForX(down.position.x))
                            launch { interactionSource.emit(PressInteraction.Release(press)) }
                            currentOnValueChangeFinished?.invoke()
                        } else {
                            if (dragStart != null) {
                                launch { interactionSource.emit(DragInteraction.Cancel(dragStart)) }
                            }
                            launch { interactionSource.emit(PressInteraction.Cancel(press)) }
                        }
                    }
                }
            }
        }
    } else {
        Modifier
    }

    val keyModifier = if (enabled) {
        Modifier.onPreviewKeyEvent { keyEvent ->
            if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val direction = when (keyEvent.key) {
                Key.DirectionRight, Key.DirectionUp -> if (isRtl) -1 else 1
                Key.DirectionLeft, Key.DirectionDown -> if (isRtl) 1 else -1
                else -> 0
            }
            if (direction == 0) {
                false
            } else {
                val next = computeSliderKeyboardStepValue(currentValue, currentValueRange, currentSteps, direction)
                if (next != currentValue) {
                    feedback.perform(RavenFeedbackEffect.TAB_SWITCH, hapticOnly = true)
                    currentOnValueChange(next)
                    currentOnValueChangeFinished?.invoke()
                }
                true
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(SliderTouchHeight)
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .then(keyModifier)
            .then(gestureModifier)
            .progressSemantics(clampedValue, valueRange, steps)
            .semantics(mergeDescendants = true) {
                if (!enabled) disabled()
                setProgress { target ->
                    if (!enabled) return@setProgress false
                    val targetFraction = normalizeSliderValue(target, valueRange)
                    val snapped = sliderValueFromFraction(targetFraction, valueRange, steps)
                    if (snapped == clampedValue) {
                        false
                    } else {
                        onValueChange(snapped)
                        onValueChangeFinished?.invoke()
                        true
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(SliderTouchHeight)
                .ravenMotionFrameRate(active = isAnimating),
        ) {
            val padPx = SliderHorizontalPad.toPx()
            val trackStart = padPx
            val trackEnd = (size.width - padPx).coerceAtLeast(trackStart + 1f)
            val trackWidth = trackEnd - trackStart
            val centerY = size.height * 0.5f

            val emphasis = dragEmphasisState.value.coerceIn(0f, 1f)
            val trackHeight = lerpSlider(SliderRestTrackHeight.toPx(), SliderDragTrackHeight.toPx(), emphasis)
            val trackTop = centerY - trackHeight * 0.5f
            val trackCorner = CornerRadius(trackHeight * 0.5f, trackHeight * 0.5f)
            val disabledAlpha = if (enabled) 1f else 0.42f

            val visualFraction = if (isRtl) 1f - normalizedFraction else normalizedFraction
            val thumbX = trackStart + trackWidth * visualFraction
            val activeLeft = if (isRtl) thumbX else trackStart
            val activeRight = if (isRtl) trackEnd else thumbX
            val activeWidth = (activeRight - activeLeft).coerceAtLeast(0f)

            // 1. Recessed obsidian inactive track groove
            drawRoundRect(
                color = inactiveTrackColor.copy(alpha = disabledAlpha),
                topLeft = Offset(trackStart, trackTop),
                size = Size(trackWidth, trackHeight),
                cornerRadius = trackCorner,
            )
            if (!reduceTransparency) {
                drawRoundRect(
                    color = colors.hairline.copy(alpha = 0.08f * disabledAlpha),
                    topLeft = Offset(trackStart, trackTop),
                    size = Size(trackWidth, trackHeight),
                    cornerRadius = trackCorner,
                    style = Stroke(width = 0.5.dp.toPx()),
                )
            }

            // 2. Cinema Crimson luminous active beam + soft aura
            if (activeWidth > 0.5f) {
                val activeStartColor = activeTrackColor.copy(alpha = 0.78f * disabledAlpha)
                val activeEndColor = activeTrackColor.copy(alpha = disabledAlpha)
                val gradientColors = if (isRtl) {
                    listOf(activeEndColor, activeStartColor)
                } else {
                    listOf(activeStartColor, activeEndColor)
                }
                if (!reduceTransparency && enabled) {
                    val glowHeight = trackHeight + 4.dp.toPx() * (0.45f + 0.55f * emphasis)
                    drawRoundRect(
                        color = activeTrackColor.copy(alpha = 0.16f + 0.10f * emphasis),
                        topLeft = Offset(activeLeft, centerY - glowHeight * 0.5f),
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
                    size = Size(activeWidth, trackHeight),
                    cornerRadius = trackCorner,
                )
            }

            // 3. Discrete tick micro-dots when steps > 0
            if (tickFractions.isNotEmpty()) {
                val tickRadius = 1.35.dp.toPx()
                val thumbExclusionPx = (SliderRestThumbRadius.toPx() + 2.dp.toPx())
                for (tick in tickFractions) {
                    val tickVisual = if (isRtl) 1f - tick else tick
                    val tickX = trackStart + trackWidth * tickVisual
                    if (abs(tickX - thumbX) < thumbExclusionPx) continue
                    val isTickActive = tick <= normalizedFraction + 0.0005f
                    drawCircle(
                        color = if (isTickActive) {
                            colors.inkPrimary.copy(alpha = 0.72f * disabledAlpha)
                        } else {
                            colors.inkTertiary.copy(alpha = 0.55f * disabledAlpha)
                        },
                        radius = tickRadius,
                        center = Offset(tickX, centerY),
                    )
                }
            }

            // 4. Optical ring thumb with drag-expanded halo & precision center eye
            val thumbCenter = Offset(thumbX, centerY)
            val thumbRadius = lerpSlider(SliderRestThumbRadius.toPx(), SliderDragThumbRadius.toPx(), emphasis)

            if (!reduceTransparency && enabled && (emphasis > 0.02f || isFocused)) {
                val haloFactor = maxOf(emphasis, if (isFocused) 0.7f else 0f)
                val haloRadius = lerpSlider(thumbRadius * 1.2f, SliderThumbHaloRadius.toPx(), haloFactor)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            activeTrackColor.copy(alpha = 0.34f * haloFactor),
                            activeTrackColor.copy(alpha = 0.10f * haloFactor),
                            Color.Transparent,
                        ),
                        center = thumbCenter,
                        radius = haloRadius,
                    ),
                    radius = haloRadius,
                    center = thumbCenter,
                )
            }

            // Contact shadow for obsidian elevation
            if (enabled) {
                drawCircle(
                    color = colors.canvas.copy(alpha = 0.45f),
                    radius = thumbRadius + 0.75.dp.toPx(),
                    center = Offset(thumbX, centerY + 1.dp.toPx()),
                )
            }

            // Outer jewel ring body
            val resolvedThumbFill = if (enabled) thumbColor else colors.inkTertiary.copy(alpha = 0.65f)
            drawCircle(
                color = resolvedThumbFill,
                radius = thumbRadius,
                center = thumbCenter,
            )

            // Subtle obsidian/crimson precision ring bezel
            val bezelColor = when {
                !enabled -> colors.outlineSubtle
                emphasis > 0.05f || isFocused -> activeTrackColor.copy(alpha = 0.65f + 0.35f * emphasis)
                else -> colors.canvas.copy(alpha = 0.28f)
            }
            drawCircle(
                color = bezelColor,
                radius = thumbRadius - 0.75.dp.toPx(),
                center = thumbCenter,
                style = Stroke(width = (1.dp + 0.75.dp * emphasis).toPx()),
            )

            // Inner precision eye dot (crimson core on obsidian-white disc)
            val coreRadius = lerpSlider(2.2.dp.toPx(), 3.2.dp.toPx(), emphasis)
            drawCircle(
                color = activeTrackColor.copy(alpha = if (enabled) 0.92f else 0.45f),
                radius = coreRadius,
                center = thumbCenter,
            )
        }
    }
}

private fun lerpSlider(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction
