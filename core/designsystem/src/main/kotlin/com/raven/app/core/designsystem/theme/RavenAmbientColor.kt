package com.raven.app.core.designsystem.theme

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import kotlin.math.abs

private const val AMBIENT_SAMPLE_GRID: Int = 16
private const val HUE_BUCKETS: Int = 12
private const val MIN_SAMPLE_ALPHA: Int = 128

/**
 * Pure Kotlin lightweight dominant ambient color sampler for cover thumbnails.
 *
 * Samples a 16×16 grid from [bitmap] without allocating an intermediate scaled bitmap or pulling
 * any third-party Palette library, then desaturates and clamps lightness so the resulting tint
 * pairs cleanly with [ambientHeroGlow] (`alpha <= 0.18f`) on Dark Obsidian `#09090B`.
 *
 * Falls back to [fallback] when [bitmap] is null, recycled, empty, or purely grayscale.
 */
fun extractAmbientCoverColor(
    bitmap: Bitmap?,
    fallback: Color = RavenColors.Crimson,
): Color {
    if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
        return fallback
    }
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
                samples[idx++] = bitmap.getPixel(px, py)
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

        // Ignore extreme shadows, blown highlights, and near-achromatic pixels
        if (lightness < 0.08 || lightness > 0.92 || delta < 0.08) continue

        val saturation = if (delta == 0.0) 0.0 else delta / (1.0 - abs(2.0 * lightness - 1.0))
        if (saturation < 0.14) continue

        val hueDeg = when (maxC) {
            r -> 60.0 * (((g - b) / delta) % 6.0)
            g -> 60.0 * (((b - r) / delta) + 2.0)
            else -> 60.0 * (((r - g) / delta) + 4.0)
        }.let { if (it < 0.0) it + 360.0 else it }

        val bucket = ((hueDeg / (360.0 / HUE_BUCKETS)).toInt()).coerceIn(0, HUE_BUCKETS - 1)
        val midLightnessBias = 1.0 - abs(lightness - 0.5) * 1.4
        val weight = (saturation * saturation * midLightnessBias.coerceAtLeast(0.2))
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

    val avgR = (bucketR[bestBucket] / bestWeight).toFloat().coerceIn(0f, 1f)
    val avgG = (bucketG[bestBucket] / bestWeight).toFloat().coerceIn(0f, 1f)
    val avgB = (bucketB[bestBucket] / bestWeight).toFloat().coerceIn(0f, 1f)
    return desaturateForObsidianAmbient(avgR, avgG, avgB)
}

private fun desaturateForObsidianAmbient(r: Float, g: Float, b: Float): Color {
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC
    val l = (maxC + minC) * 0.5f
    val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))
    val h = if (delta == 0f) {
        0f
    } else {
        when (maxC) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
    }

    // Tasteful low-saturation cinematic ambient range for OLED dark backgrounds
    val targetS = s.coerceIn(0.22f, 0.48f)
    val targetL = l.coerceIn(0.38f, 0.56f)
    return hslToColor(h, targetS, targetL)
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
