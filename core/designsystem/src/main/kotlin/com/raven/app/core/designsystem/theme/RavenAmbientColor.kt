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
 * Dark Obsidian `#09090B`. Keeps deep blues/violets luminous while taming glaring yellows/cyans.
 */
const val RAVEN_AMBIENT_MIN_TONE: Float = 46f
const val RAVEN_AMBIENT_MAX_TONE: Float = 60f

/** Bounded chromatic saturation for tasteful low-saturation OLED ambient glows. */
const val RAVEN_AMBIENT_MIN_SATURATION: Float = 0.24f
const val RAVEN_AMBIENT_MAX_SATURATION: Float = 0.50f

/** Minimum perceptual contrast on Dark Obsidian Canvas guaranteed by the ambient Tone floor. */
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
 * (`alpha <= 0.18f`) on Dark Obsidian `#09090B` without ever polluting the global color scheme.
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

/**
 * Computes WCAG 2.1 relative luminance `Y` in `0.0..1.0` for [color].
 */
fun computeRelativeLuminance(color: Color): Double = srgbToRelativeLuminance(
    r = color.red.toDouble().coerceIn(0.0, 1.0),
    g = color.green.toDouble().coerceIn(0.0, 1.0),
    b = color.blue.toDouble().coerceIn(0.0, 1.0),
)

/**
 * Computes HCT perceptual Tone (exact CIE 1976 `L*`) in `0f..100f`.
 */
fun computePerceptualTone(color: Color): Float =
    relativeLuminanceToTone(computeRelativeLuminance(color)).toFloat().coerceIn(0f, 100f)

/**
 * Computes WCAG 2.1 contrast ratio (`1.0..21.0`) between [foreground] and [background].
 */
fun computeWcagContrastRatio(foreground: Color, background: Color): Float {
    val l1 = computeRelativeLuminance(foreground)
    val l2 = computeRelativeLuminance(background)
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return ((lighter + 0.05) / (darker + 0.05)).toFloat()
}

/**
 * Converts an sRGB [color] into an HCT-aligned [RavenPerceptualColor] (`hueDegrees`, perceptual
 * `chroma`, exact CIE `L*` `tone`).
 */
fun toPerceptualHctApprox(color: Color): RavenPerceptualColor {
    val r = color.red.toDouble().coerceIn(0.0, 1.0)
    val g = color.green.toDouble().coerceIn(0.0, 1.0)
    val b = color.blue.toDouble().coerceIn(0.0, 1.0)
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC
    val hue = if (delta == 0.0) 0f else rgbToHueDegrees(r, g, b, maxC, delta).toFloat()
    val tone = relativeLuminanceToTone(srgbToRelativeLuminance(r, g, b)).toFloat().coerceIn(0f, 100f)
    // Scale sRGB chroma by mid-tone perceptual envelope so extremes don't over-report chroma.
    val toneEnvelope = (1f - abs(tone - 50f) / 60f).coerceIn(0.25f, 1f)
    val chroma = (delta.toFloat() * 100f * toneEnvelope).coerceIn(0f, 100f)
    return RavenPerceptualColor(
        hueDegrees = hue,
        chroma = chroma,
        tone = tone,
    )
}

/**
 * Harmonizes any cover tint for Raven's Dark Obsidian `#09090B` canvas using HCT perceptual Tone
 * (`CIE L*`) rather than raw HSL lightness. Preserves dominant hue while clamping saturation into
 * `[minSaturation, maxSaturation]` and solving for the exact lightness that achieves perceptual
 * Tone inside `[minTone, maxTone]`.
 */
fun harmonizeAmbientTintForObsidian(
    color: Color,
    minTone: Float = RAVEN_AMBIENT_MIN_TONE,
    maxTone: Float = RAVEN_AMBIENT_MAX_TONE,
    minSaturation: Float = RAVEN_AMBIENT_MIN_SATURATION,
    maxSaturation: Float = RAVEN_AMBIENT_MAX_SATURATION,
): Color {
    val r = color.red.coerceIn(0f, 1f)
    val g = color.green.coerceIn(0f, 1f)
    val b = color.blue.coerceIn(0f, 1f)
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC
    val l = (maxC + minC) * 0.5f
    val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))
    val h = if (delta == 0f) {
        0f
    } else {
        rgbToHueDegrees(r.toDouble(), g.toDouble(), b.toDouble(), maxC.toDouble(), delta.toDouble()).toFloat()
    }

    val safeMinS = minSaturation.coerceIn(0f, 1f)
    val safeMaxS = maxSaturation.coerceIn(safeMinS, 1f)
    val safeMinTone = minTone.coerceIn(0f, 100f)
    val safeMaxTone = maxTone.coerceIn(safeMinTone, 100f)

    val targetS = s.coerceIn(safeMinS, safeMaxS)
    val currentTone = computePerceptualTone(color)
    val targetTone = currentTone.coerceIn(safeMinTone, safeMaxTone)
    val solvedLightness = solveLightnessForPerceptualTone(h, targetS, targetTone)
    return hslToColor(h, targetS, solvedLightness)
}

/**
 * Ensures [foreground] meets [minContrastRatio] against a dark [background] (defaulting to
 * [RavenColors.Canvas]) by raising its perceptual Tone along the same Hue when contrast is too low.
 */
fun ensureMinimumContrastOnObsidian(
    foreground: Color,
    background: Color = RavenColors.Canvas,
    minContrastRatio: Float = 4.5f,
): Color {
    val targetRatio = if (minContrastRatio.isFinite()) minContrastRatio.coerceIn(1f, 21f) else 4.5f
    if (computeWcagContrastRatio(foreground, background) >= targetRatio) {
        return foreground
    }
    val bgLum = computeRelativeLuminance(background)
    val neededLum = ((targetRatio * (bgLum + 0.05)) - 0.05).coerceIn(0.0, 1.0)
    val neededTone = relativeLuminanceToTone(neededLum).toFloat().coerceIn(0f, 96f)

    val r = foreground.red.coerceIn(0f, 1f)
    val g = foreground.green.coerceIn(0f, 1f)
    val b = foreground.blue.coerceIn(0f, 1f)
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC
    val l = (maxC + minC) * 0.5f
    val s = if (delta == 0f) 0f else (delta / (1f - abs(2f * l - 1f))).coerceIn(0f, 0.85f)
    val h = if (delta == 0f) {
        0f
    } else {
        rgbToHueDegrees(r.toDouble(), g.toDouble(), b.toDouble(), maxC.toDouble(), delta.toDouble()).toFloat()
    }
    val solvedLightness = solveLightnessForPerceptualTone(h, s, neededTone)
    return hslToColor(h, s, solvedLightness).copy(alpha = foreground.alpha)
}

private fun solveLightnessForPerceptualTone(hDeg: Float, s: Float, targetTone: Float): Float {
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

private fun srgbToRelativeLuminance(r: Double, g: Double, b: Double): Double =
    0.2126 * linearizeSrgbChannel(r) +
        0.7152 * linearizeSrgbChannel(g) +
        0.0722 * linearizeSrgbChannel(b)

private fun linearizeSrgbChannel(channel: Double): Double =
    if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

private fun relativeLuminanceToTone(luminance: Double): Double {
    val y = luminance.coerceIn(0.0, 1.0)
    return if (y <= CIE_EPSILON) {
        y * CIE_KAPPA
    } else {
        116.0 * cbrt(y) - 16.0
    }
}

private fun rgbToHueDegrees(r: Double, g: Double, b: Double, maxC: Double, delta: Double): Double {
    if (delta <= 0.0) return 0.0
    val raw = when (maxC) {
        r -> 60.0 * (((g - b) / delta) % 6.0)
        g -> 60.0 * (((b - r) / delta) + 2.0)
        else -> 60.0 * (((r - g) / delta) + 4.0)
    }
    return if (raw < 0.0) raw + 360.0 else raw
}

private fun hslToColor(hDeg: Float, s: Float, l: Float): Color {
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
