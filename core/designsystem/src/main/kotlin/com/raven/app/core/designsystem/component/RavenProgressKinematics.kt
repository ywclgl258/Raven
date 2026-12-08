package com.raven.app.core.designsystem.component

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// -----------------------------------------------------------------------------
// Pure-Kotlin Progress Kinematics Helpers (JVM Unit-Testable)
// -----------------------------------------------------------------------------

@Immutable
internal data class RavenCircularArcState(
    val startAngleDeg: Float,
    val sweepAngleDeg: Float,
)

@Immutable
internal data class RavenLinearSegment(
    val startFraction: Float,
    val endFraction: Float,
)

private const val CIRCULAR_ROTATION_DEG_PER_SEC: Float = 270f
private const val CIRCULAR_BREATH_PERIOD_SEC: Float = 1.45f
private const val CIRCULAR_MIN_SWEEP_DEG: Float = 44f
private const val CIRCULAR_MAX_SWEEP_DEG: Float = 252f

private const val LINEAR_SWEEP_PERIOD_SEC: Float = 1.35f

/**
 * Computes deterministic start and sweep angles (in degrees) for indeterminate
 * [RavenCircularProgress] from elapsed ambient seconds. Zero `rememberInfiniteTransition`.
 */
internal fun computeCircularIndeterminateArc(elapsedSeconds: Float): RavenCircularArcState {
    if (!elapsedSeconds.isFinite()) {
        return RavenCircularArcState(startAngleDeg = -90f, sweepAngleDeg = 120f)
    }
    val safeTime = if (elapsedSeconds < 0f) 0f else elapsedSeconds
    val cyclePos = (safeTime % CIRCULAR_BREATH_PERIOD_SEC) / CIRCULAR_BREATH_PERIOD_SEC
    // Smooth harmonic expansion/contraction + continuous orbital rotation
    val wave = 0.5f - 0.5f * cos(cyclePos * 2f * PI.toFloat())
    val sweep = CIRCULAR_MIN_SWEEP_DEG + (CIRCULAR_MAX_SWEEP_DEG - CIRCULAR_MIN_SWEEP_DEG) * wave
    val phaseDrift = sin(cyclePos * 2f * PI.toFloat()) * 32f
    val start = ((safeTime * CIRCULAR_ROTATION_DEG_PER_SEC + phaseDrift - 90f) % 360f + 360f) % 360f
    return RavenCircularArcState(
        startAngleDeg = start,
        sweepAngleDeg = sweep.coerceIn(CIRCULAR_MIN_SWEEP_DEG, CIRCULAR_MAX_SWEEP_DEG),
    )
}

/**
 * Computes normalized `[startFraction, endFraction]` in `0f..1f` for indeterminate
 * [RavenLinearProgress] from elapsed ambient seconds.
 */
internal fun computeLinearIndeterminateSegment(elapsedSeconds: Float): RavenLinearSegment {
    if (!elapsedSeconds.isFinite()) {
        return RavenLinearSegment(startFraction = 0.25f, endFraction = 0.75f)
    }
    val safeTime = if (elapsedSeconds < 0f) 0f else elapsedSeconds
    val t = (safeTime % LINEAR_SWEEP_PERIOD_SEC) / LINEAR_SWEEP_PERIOD_SEC
    // Head accelerates early and slows near the right edge; tail catches up smoothly
    val head = easeOutCubic((t * 1.25f).coerceIn(0f, 1f))
    val tail = easeInOutCubic(((t - 0.22f) / 0.78f).coerceIn(0f, 1f))
    val start = tail.coerceIn(0f, 1f)
    val end = head.coerceIn(start, 1f)
    return RavenLinearSegment(startFraction = start, endFraction = end)
}

/** Clamps a determinate progress fraction safely into `0f..1f`. */
internal fun sanitizeProgressFraction(raw: Float): Float =
    if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f

private fun easeOutCubic(x: Float): Float {
    val inv = 1f - x.coerceIn(0f, 1f)
    return 1f - inv * inv * inv
}

private fun easeInOutCubic(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return if (t < 0.5f) {
        4f * t * t * t
    } else {
        val f = -2f * t + 2f
        1f - (f * f * f) * 0.5f
    }
}
