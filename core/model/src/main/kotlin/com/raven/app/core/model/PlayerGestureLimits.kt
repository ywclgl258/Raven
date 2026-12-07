package com.raven.app.core.model

/** Canonical tuning range for gesture seek sensitivity (milliseconds-per-dp feel). */
object PlayerGestureLimits {
    const val MIN: Int = 30
    const val MAX: Int = 300
    const val DEFAULT: Int = 90

    fun clamp(value: Int): Int = value.coerceIn(MIN, MAX)
}
