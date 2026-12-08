package com.raven.app.feature.player

import java.util.Locale
import kotlin.math.abs

/** Formats playback speeds deterministically without locale decimal commas (`1.0×`, `1.25×`, `2.0×`). */
fun formatSpeedLabel(speed: Float): String {
    val safe = if (speed.isFinite() && speed > 0f) speed else 1.0f
    val hundredths = (safe * 100f + 0.5f).toInt()
    val whole = hundredths / 100
    val rem = hundredths % 100
    return when {
        rem == 0 -> "$whole.0×"
        rem % 10 == 0 -> "$whole.${rem / 10}×"
        else -> String.format(Locale.US, "%d.%02d×", whole, rem)
    }
}

/** Rounds slider floats cleanly to [step] increments (e.g., `0.25f` for playback speed). */
fun snapFloatToStep(value: Float, step: Float, min: Float, max: Float): Float {
    if (!value.isFinite() || step <= 0f) return min
    val steps = ((value - min) / step + 0.5f).toInt()
    val snapped = (min + steps * step).coerceIn(min, max)
    return if (abs(snapped - min) < 0.001f) min else snapped
}
