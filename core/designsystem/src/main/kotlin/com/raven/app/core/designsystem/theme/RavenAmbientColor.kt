package com.raven.app.core.designsystem.theme

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.get
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow

private const val AMBIENT_SAMPLE_GRID: Int = 16
private const val HUE_BUCKETS: Int = 12
private const val MIN_SAMPLE_ALPHA: Int = 128
private const val TONE_SOLVER_ITERATIONS: Int = 18
private const val CIE_EPSILON: Double = 216.0 / 24389.0
private const val CIE_KAPPA: Double = 24389.0 / 27.0

/**
 * Perceptual HCT Tone (`CIE L*`, `0..100`) bounds for cover ambient tints rendered over
 * HarmonyOS Dark `#09090B`. Keeps deep blues/violets luminous while taming glaring yellows/cyans.
 */
const val RAVEN_AMBIENT_MIN_TONE: Float = 46f
const val RAVEN_AMBIENT_MAX_TONE: Float = 60f

/** Bounded chromatic saturation for tasteful low-saturation OLED ambient glows. */
const val RAVEN_AMBIENT_MIN_SATURATION: Float = 0.24f
const val RAVEN_AMBIENT_MAX_SATURATION: Float = 0.50f

/** Minimum perceptual contrast on HarmonyOS Dark Canvas guaranteed by the ambient Tone floor. */
const val RAVEN_AMBIENT_MIN_CONTRAST_ON_CANVAS: Float = 3.5f

/**
 * Lightweight HCT-aligned perceptual descriptor (`hue` in `0..360`, bounded perceptual `chroma`
 * in `0..100`, exact CIE 1976 `L*` `tone` in `0..100`).
 */
@Immutable
data class RavenPerceptualColor(
    val hueDegrees: Float,
    val chroma: Float,
    val tone: Float,
)

/**
 * Pure Kotlin lightweight dominant ambient color sampler for cover thumbnails.
 *
 * Samples a 16×16 grid from [bitmap] without allocating an intermediate scaled bitmap or pulling
 * any third-party Palette library, then harmonizes the dominant hue through HCT perceptual Tone
 * (`CIE L*`) and chroma constraints so the resulting tint pairs cleanly with [ambientHeroGlow]
 * (`alpha <= 0.18f`) on HarmonyOS Dark `#09090B` without ever polluting the global color scheme.
 *
 * Falls back to [fallback] when [bitmap] is null, recycled, empty, or purely grayscale.
 */
fun extractAmbientCoverColor(
    bitmap: Bitmap?,
    fallback: Color = RavenColors.Crimson,
): Color {
    if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return fallback
    return runCatching {
        val w = bitmap.width
        val h = bitmap.height
        val cols = minOf(AMBIENT_SAMPLE_GRID, w)
        val rows = minOf(AMBIENT_SAMPLE_GRID, h)
        val samples = IntArray(cols * rows)
        var idx = 0
        for (row in 0 until rows) {
            val py = (((row + 0.5f) / rows) * h).toInt().coerceIn(0, h - 1)
            for (col in 0 until cols) {
                val px = (((col + 0.5f) / cols) * w).toInt().coerceIn(0, w - 1)
                samples[idx++] = bitmap[px, py]
            }
        }
        extractAmbientCoverColorFromArgb(samples, fallback)
    }.getOrDefault(fallback)
}

/**
 * Pure JVM-testable core of [extractAmbientCoverColor] operating on packed ARGB pixel values.
 */
fun extractAmbientCoverColorFromArgb(
    argbPixels: IntArray,
    fallback: Color = RavenColors.Crimson,
): Color {
    if (argbPixels.isEmpty()) return fallback

    val bucketWeight = DoubleArray(HUE_BUCKETS)
    val bucketR = DoubleArray(HUE_BUCKETS)
    val bucketG = DoubleArray(HUE_BUCKETS)
    val bucketB = DoubleArray(HUE_BUCKETS)

    for (argb in argbPixels) {
        val alpha = (argb ushr 24) and 0xFF
        if (alpha < MIN_SAMPLE_ALPHA) continue
        val r = ((argb ushr 16) and 0xFF) / 255.0
        val g = ((argb ushr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0

        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val delta = maxC - minC
        val lightness = (maxC + minC) * 0.5
        val tone = relativeLuminanceToTone(srgbToRelativeLuminance(r, g, b))

        // Ignore deep shadows, blown white highlights, and near-achromatic pixels while preserving
        // high-luminance saturated hues (such as bright yellows/cyans) for Tone harmonization.
        if (tone < 10.0 || minC > 0.92 || delta < 0.08) continue

        val saturation = if (delta == 0.0) 0.0 else delta / (1.0 - abs(2.0 * lightness - 1.0))
        if (saturation < 0.14) continue

        val hueDeg = rgbToHueDegrees(r, g, b, maxC, delta)
        val bucket = ((hueDeg / (360.0 / HUE_BUCKETS)).toInt()).coerceIn(0, HUE_BUCKETS - 1)
        val midToneBias = (1.0 - abs(tone - 52.0) / 52.0).coerceAtLeast(0.22)
        val weight = saturation * saturation * midToneBias
        bucketWeight[bucket] += weight
        bucketR[bucket] += r * weight
        bucketG[bucket] += g * weight
        bucketB[bucket] += b * weight
    }

    var bestBucket = -1
    var bestWeight = 0.0
    for (i in 0 until HUE_BUCKETS) {
        if (bucketWeight[i] > bestWeight) {
            bestWeight = bucketWeight[i]
            bestBucket = i
        }
    }
    if (bestBucket < 0 || bestWeight <= 0.0) return fallback

    val avgColor = Color(
        red = (bucketR[bestBucket] / bestWeight).toFloat().coerceIn(0f, 1f),
        green = (bucketG[bestBucket] / bestWeight).toFloat().coerceIn(0f, 1f),
        blue = (bucketB[bestBucket] / bestWeight).toFloat().coerceIn(0f, 1f),
        alpha = 1f,
    )
    return harmonizeAmbientTintForObsidian(avgColor)
}

internal fun solveLightnessForPerceptualTone(hDeg: Float, s: Float, targetTone: Float): Float {
    var lo = 0f
    var hi = 1f
    val clampedTarget = targetTone.coerceIn(0f, 100f)
    repeat(TONE_SOLVER_ITERATIONS) {
        val mid = (lo + hi) * 0.5f
        val tone = computePerceptualTone(hslToColor(hDeg, s, mid))
        if (tone < clampedTarget) {
            lo = mid
        } else {
            hi = mid
        }
    }
    return (lo + hi) * 0.5f
}

internal fun srgbToRelativeLuminance(r: Double, g: Double, b: Double): Double =
    0.2126 * linearizeSrgbChannel(r) +
        0.7152 * linearizeSrgbChannel(g) +
        0.0722 * linearizeSrgbChannel(b)

private fun linearizeSrgbChannel(channel: Double): Double =
    if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

internal fun relativeLuminanceToTone(luminance: Double): Double {
    val y = luminance.coerceIn(0.0, 1.0)
    return if (y <= CIE_EPSILON) {
        y * CIE_KAPPA
    } else {
        116.0 * cbrt(y) - 16.0
    }
}

internal fun rgbToHueDegrees(r: Double, g: Double, b: Double, maxC: Double, delta: Double): Double {
    if (delta <= 0.0) return 0.0
    val raw = when (maxC) {
        r -> 60.0 * (((g - b) / delta) % 6.0)
        g -> 60.0 * (((b - r) / delta) + 2.0)
        else -> 60.0 * (((r - g) / delta) + 4.0)
    }
    return if (raw < 0.0) raw + 360.0 else raw
}

internal fun hslToColor(hDeg: Float, s: Float, l: Float): Color {
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((hDeg / 60f) % 2f - 1f))
    val m = l - c * 0.5f
    val (r1, g1, b1) = when {
        hDeg < 60f -> Triple(c, x, 0f)
        hDeg < 120f -> Triple(x, c, 0f)
        hDeg < 180f -> Triple(0f, c, x)
        hDeg < 240f -> Triple(0f, x, c)
        hDeg < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = 1f,
    )
}
