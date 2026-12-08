package com.raven.app.core.designsystem.motion

import kotlinx.coroutines.delay

private const val MIN_STEPPED_PROGRESS_INTERVAL_MS: Long = 16L

/** Discrete progress after [stepIndex] of [steps] steps. */
internal fun steppedProgress(stepIndex: Int, steps: Int): Float {
    if (steps <= 0) return 1f
    return (stepIndex.toFloat() / steps).coerceIn(0f, 1f)
}

/**
 * Drives a long linear progress (seconds) in [steps] discrete updates using timers instead of
 * vsync callbacks. A 6s bar that is ~80px wide moves < 1px per 120Hz frame; requesting every frame
 * would keep LTPO panels from ever idling down on the page that shows it.
 */
internal suspend fun runSteppedProgress(
    totalMillis: Long,
    steps: Int = RAVEN_STEPPED_PROGRESS_STEPS,
    onProgress: (Float) -> Unit,
) {
    if (totalMillis <= 0L || steps <= 0) {
        onProgress(1f)
        return
    }
    val stepMillis = (totalMillis / steps).coerceAtLeast(MIN_STEPPED_PROGRESS_INTERVAL_MS)
    val effectiveSteps = (totalMillis / stepMillis).toInt().coerceAtLeast(1)
    onProgress(0f)
    for (step in 1..effectiveSteps) {
        delay(stepMillis)
        onProgress(steppedProgress(step, effectiveSteps))
    }
}
