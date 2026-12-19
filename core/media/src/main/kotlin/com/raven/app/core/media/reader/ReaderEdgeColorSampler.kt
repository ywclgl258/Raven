package com.raven.app.core.media.reader

import android.graphics.Bitmap
import kotlin.math.roundToInt

/**
 * Pure-Kotlin OLED-friendly edge color sampler for reader letterbox/pillarbox backgrounds.
 *
 * Samples a [DEFAULT_EDGE_BAND_PX] (4px) band around all four edges of a page, averages the opaque
 * border pixels, and applies darkening attenuation (`darkenFactor` + `maxChannel`) so the resulting
 * ambient blend color softly harmonizes with the page border without breaking OLED low-glare dark
 * viewing (pure black edges stay true black; bright white paper margins attenuate to soft charcoal).
 */
object ReaderEdgeColorSampler {
    const val DEFAULT_EDGE_BAND_PX: Int = 4
    const val DEFAULT_OLED_FALLBACK_ARGB: Int = 0xFF000000.toInt() // HarmonyOS background_primary (dark)
    const val DEFAULT_DARKEN_FACTOR: Float = 0.18f
    const val DEFAULT_MAX_CHANNEL: Int = 48
    private const val MIN_SAMPLE_ALPHA: Int = 128
    private const val MAX_SAMPLES_PER_LINE: Int = 64

    fun sample(
        reader: PagePixelLineReader,
        edgeBandPx: Int = DEFAULT_EDGE_BAND_PX,
        darkenFactor: Float = DEFAULT_DARKEN_FACTOR,
        maxChannel: Int = DEFAULT_MAX_CHANNEL,
        fallbackArgb: Int = DEFAULT_OLED_FALLBACK_ARGB,
    ): Int {
        val width = reader.width
        val height = reader.height
        if (width <= 0 || height <= 0) return fallbackArgb

        val band = minOf(edgeBandPx.coerceAtLeast(1), width, height)
        val buffer = IntArray(maxOf(width, height))
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0L

        fun accumulateLine(horizontal: Boolean, x: Int, y: Int, length: Int) {
            if (length <= 0) return
            reader.readLine(horizontal, x, y, length, buffer)
            val step = maxOf(1, length / MAX_SAMPLES_PER_LINE)
            var index = 0
            while (index < length) {
                val pixel = buffer[index]
                if ((pixel ushr 24) >= MIN_SAMPLE_ALPHA) {
                    rSum += (pixel ushr 16) and 0xFF
                    gSum += (pixel ushr 8) and 0xFF
                    bSum += pixel and 0xFF
                    count += 1L
                }
                index += step
            }
        }

        // Top band
        for (y in 0 until band) {
            accumulateLine(horizontal = true, x = 0, y = y, length = width)
        }
        // Bottom band (avoid duplicating rows already sampled by the top band on tiny images)
        val bottomStart = maxOf(band, height - band)
        for (y in bottomStart until height) {
            accumulateLine(horizontal = true, x = 0, y = y, length = width)
        }
        // Left & right vertical bands strictly between top and bottom bands (avoid corner double-count)
        val verticalLength = bottomStart - band
        if (verticalLength > 0) {
            for (x in 0 until band) {
                accumulateLine(horizontal = false, x = x, y = band, length = verticalLength)
            }
            val rightStart = maxOf(band, width - band)
            for (x in rightStart until width) {
                accumulateLine(horizontal = false, x = x, y = band, length = verticalLength)
            }
        }

        if (count == 0L) return fallbackArgb

        val safeFactor = if (darkenFactor.isFinite()) darkenFactor.coerceIn(0f, 1f) else DEFAULT_DARKEN_FACTOR
        val channelCap = maxChannel.coerceIn(0, 255)
        val r = ((rSum.toFloat() / count) * safeFactor).roundToInt().coerceIn(0, channelCap)
        val g = ((gSum.toFloat() / count) * safeFactor).roundToInt().coerceIn(0, channelCap)
        val b = ((bSum.toFloat() / count) * safeFactor).roundToInt().coerceIn(0, channelCap)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Android [Bitmap] convenience wrapper reading one edge line at a time into a single buffer. */
    fun sampleBitmap(
        bitmap: Bitmap,
        edgeBandPx: Int = DEFAULT_EDGE_BAND_PX,
        darkenFactor: Float = DEFAULT_DARKEN_FACTOR,
        maxChannel: Int = DEFAULT_MAX_CHANNEL,
        fallbackArgb: Int = DEFAULT_OLED_FALLBACK_ARGB,
    ): Int {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return fallbackArgb
        return sample(
            reader = object : PagePixelLineReader {
                override val width: Int = bitmap.width
                override val height: Int = bitmap.height

                override fun readLine(horizontal: Boolean, x: Int, y: Int, count: Int, dest: IntArray) {
                    if (horizontal) {
                        bitmap.getPixels(dest, 0, count, x, y, count, 1)
                    } else {
                        bitmap.getPixels(dest, 0, 1, x, y, 1, count)
                    }
                }
            },
            edgeBandPx = edgeBandPx,
            darkenFactor = darkenFactor,
            maxChannel = maxChannel,
            fallbackArgb = fallbackArgb,
        )
    }
}
