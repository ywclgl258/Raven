package com.raven.app.core.common

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Formats a playback speed multiplier with deterministic, locale-independent digits.
 *
 * The value is rounded to the nearest hundredth (half away from zero), then rendered with at
 * least [minFractionDigits] and at most [maxFractionDigits] decimal places; trailing zeros above
 * the minimum are trimmed. Non-finite inputs are rendered verbatim (`NaN×`, `Infinity×`).
 *
 * `formatSpeedValue(1.5f, 1, 2)` → `1.5×`; `formatSpeedValue(1f, 0, 2)` → `1×`;
 * `formatSpeedValue(1.5f, 2, 2)` → `1.50×`.
 */
fun formatSpeedValue(speed: Float, minFractionDigits: Int, maxFractionDigits: Int): String {
    if (!speed.isFinite()) return "$speed×"
    val hundredths = (speed * 100f).roundToInt()
    val sign = if (hundredths < 0) "-" else ""
    val magnitude = abs(hundredths)
    val whole = magnitude / 100
    val remainder = magnitude % 100
    val minKeep = minFractionDigits.coerceIn(0, 2)
    val maxKeep = maxFractionDigits.coerceIn(minKeep, 2)
    val fraction = when {
        maxKeep == 0 -> ""
        remainder == 0 -> if (minKeep > 0) "." + "0".repeat(minKeep) else ""
        else -> {
            val digits = remainder.toString().padStart(2, '0')
            var end = maxKeep
            while (end > minKeep && digits[end - 1] == '0') end--
            "." + digits.substring(0, end)
        }
    }
    return "$sign$whole$fraction×"
}
