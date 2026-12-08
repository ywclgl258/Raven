package com.raven.app.feature.player

import com.raven.app.core.common.formatSpeedValue
import kotlin.math.abs

/** Formats playback speeds deterministically without locale decimal commas (`1.0×`, `1.25×`, `2.0×`). */
fun formatSpeedLabel(speed: Float): String {
    val safe = if (speed.isFinite() && speed > 0f) speed else 1.0f
    return formatSpeedValue(safe, minFractionDigits = 1, maxFractionDigits = 2)
}

/** Rounds slider floats cleanly to [step] increments (e.g., `0.25f` for playback speed). */
fun snapFloatToStep(value: Float, step: Float, min: Float, max: Float): Float {
    if (!value.isFinite() || step <= 0f) return min
    val steps = ((value - min) / step + 0.5f).toInt()
    val snapped = (min + steps * step).coerceIn(min, max)
    return if (abs(snapped - min) < 0.001f) min else snapped
}
