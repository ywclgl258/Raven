package com.raven.app.core.designsystem.component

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
