package com.raven.app.core.designsystem.motion

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * 星尘背景的纯 Kotlin 模型：确定性随机、闪烁与上升漂移。
 * 不依赖 Android/Compose 运行时，坐标全部归一化到 0..1，方便单测与跨尺寸复用。
 */

/** One star in normalized space. Immutable so a field can be shared across recompositions. */
@Immutable
data class RavenStar(
    val x: Float,
    val y: Float,
    val radiusDp: Float,
    val baseAlpha: Float,
    val twinkleHz: Float,
    val phase: Float,
    /** Upward drift in normalized heights per second. */
    val driftPerSecond: Float,
    /** A few stars pick up the brand accent; the rest stay neutral ink. */
    val accent: Boolean,
)

internal const val STARDUST_MAX_STARS: Int = 160
internal const val STARDUST_DP2_PER_STAR: Float = 2_600f
internal const val STARDUST_ACCENT_RATIO: Float = 0.12f
private const val TWO_PI: Float = (2.0 * PI).toFloat()

/** Star count for a field of [widthDp] x [heightDp], scaled by [density] (0..2) and capped. */
internal fun stardustCount(widthDp: Float, heightDp: Float, density: Float = 1f): Int {
    if (!widthDp.isFinite() || !heightDp.isFinite() || widthDp <= 0f || heightDp <= 0f) return 0
    val safeDensity = if (density.isFinite()) density.coerceIn(0f, 2f) else 1f
    val raw = widthDp * heightDp / STARDUST_DP2_PER_STAR * safeDensity
    return raw.toInt().coerceIn(0, STARDUST_MAX_STARS)
}

/** Deterministic SplitMix-style generator: the same seed always draws the same sky. */
private class StardustRandom(seed: Long) {
    private var state = seed xor 0x5DEECE66DL

    fun nextFloat(): Float {
        state += -0x61c8864680b583ebL
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        z = z xor (z ushr 31)
        return ((z ushr 40).toFloat() / (1L shl 24).toFloat())
    }

    fun range(min: Float, max: Float): Float = min + (max - min) * nextFloat()
}

/** Generates [count] stars. Small stars dominate (square-root bias) to keep the field calm. */
fun generateStardust(count: Int, seed: Long = 7L): List<RavenStar> {
    if (count <= 0) return emptyList()
    val random = StardustRandom(seed)
    return List(count.coerceAtMost(STARDUST_MAX_STARS)) {
        val sizeRoll = random.nextFloat()
        val radius = 0.45f + 1.15f * sizeRoll * sizeRoll
        RavenStar(
            x = random.nextFloat(),
            y = random.nextFloat(),
            radiusDp = radius,
            baseAlpha = random.range(0.22f, 0.72f),
            twinkleHz = random.range(0.12f, 0.46f),
            phase = random.range(0f, TWO_PI),
            // Bigger stars read as "closer" and drift slightly faster (parallax).
            driftPerSecond = 0.0035f + 0.010f * sqrt(sizeRoll),
            accent = random.nextFloat() < STARDUST_ACCENT_RATIO,
        )
    }
}

/** Twinkling alpha at [timeSeconds], always inside `0..baseAlpha`. */
internal fun starAlphaAt(star: RavenStar, timeSeconds: Float): Float {
    if (!timeSeconds.isFinite()) return star.baseAlpha
    val wave = sin(TWO_PI * star.twinkleHz * timeSeconds + star.phase)
    return (star.baseAlpha * (0.55f + 0.45f * wave)).coerceIn(0f, star.baseAlpha)
}

/** Normalized vertical position after drifting upward for [timeSeconds], wrapped into `0..1`. */
internal fun starYAt(star: RavenStar, timeSeconds: Float): Float {
    if (!timeSeconds.isFinite()) return star.y
    val raw = star.y - star.driftPerSecond * timeSeconds
    return raw - floor(raw)
}

/** Horizontal sway of a few thousandths of the width, so the field never looks like a conveyor belt. */
internal fun starXAt(star: RavenStar, timeSeconds: Float): Float {
    if (!timeSeconds.isFinite()) return star.x
    return star.x + 0.004f * sin(0.11f * timeSeconds + star.phase)
}

/** Breathing scale/alpha driver in `-1..1` with a slow 7s period (smooth, never stops). */
internal fun breathingWave(timeSeconds: Float, periodSeconds: Float = 7f): Float {
    if (!timeSeconds.isFinite() || !periodSeconds.isFinite() || periodSeconds <= 0f) return 0f
    return sin(TWO_PI * timeSeconds / periodSeconds)
}
