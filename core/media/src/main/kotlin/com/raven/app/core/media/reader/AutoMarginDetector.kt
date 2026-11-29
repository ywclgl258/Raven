package com.raven.app.core.media.reader

import kotlin.math.roundToInt

/**
 * Retained page bounds as fractions of the original width and height.
 * Each inset is clamped to [AutoMarginDetector.MAX_TRIM_FRACTION] at detection.
 */
data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    /** Fraction of the page width that survives the trim. */
    val contentWidthFraction: Float
        get() = right - left

    /** Fraction of the page height that survives the trim. */
    val contentHeightFraction: Float
        get() = bottom - top

    companion object {
        val NONE: NormalizedCropRect = NormalizedCropRect()
    }
}

/** Integer source rectangle of a page bitmap that survives a [NormalizedCropRect] trim. */
data class SourceCropBounds(
    val offsetX: Int,
    val offsetY: Int,
    val width: Int,
    val height: Int,
)

/**
 * Maps normalized margins onto a concrete `[width] x [height]` page, guaranteeing at least a
 * 1px-wide/tall source rectangle so `drawImage`/`BitmapPainter` never receives an empty region.
 */
fun NormalizedCropRect.toSourceBounds(width: Int, height: Int): SourceCropBounds {
    if (width <= 0 || height <= 0) return SourceCropBounds(0, 0, 0, 0)
    val maxTrim = AutoMarginDetector.MAX_TRIM_FRACTION
    val leftPx = (left.coerceIn(0f, maxTrim) * width).roundToInt().coerceIn(0, width - 1)
    val topPx = (top.coerceIn(0f, maxTrim) * height).roundToInt().coerceIn(0, height - 1)
    val rightPx = ((1f - right).coerceIn(0f, maxTrim) * width).roundToInt().coerceIn(0, width - 1 - leftPx)
    val bottomPx = ((1f - bottom).coerceIn(0f, maxTrim) * height).roundToInt().coerceIn(0, height - 1 - topPx)
    return SourceCropBounds(
        offsetX = leftPx,
        offsetY = topPx,
        width = (width - leftPx - rightPx).coerceAtLeast(1),
        height = (height - topPx - bottomPx).coerceAtLeast(1),
    )
}

/**
 * Random-access line reader over page pixels (row-major ARGB). Implemented for
 * [android.graphics.Bitmap] by [AutoMarginBitmapScanner] and by plain arrays in JVM tests.
 */
interface PagePixelLineReader {
    val width: Int
    val height: Int

    /**
     * Copies [count] consecutive ARGB pixels into [dest] starting at index `0`.
     * When [horizontal] the line starts at `(x, y)` advancing in `+x`; otherwise it starts at
     * `(x, y)` advancing in `+y`.
     */
    fun readLine(horizontal: Boolean, x: Int, y: Int, count: Int, dest: IntArray)
}

/**
 * Detects near-white / near-black scan borders around a decoded page by sampling every
 * [SAMPLE_STEP_PX] pixels along the outermost rows and columns, walking inward until the
 * border color breaks.
 *
 * Scans each side independently and stops where sampled pixels stop matching its border tone.
 * The workspace is a single reusable line buffer.
 */
object AutoMarginDetector {
    const val MAX_TRIM_FRACTION: Float = 0.22f
    const val SAMPLE_STEP_PX: Int = 8
    private const val MIN_TRIM_PX = 4
    private const val WHITE_MIN_CHANNEL = 224
    private const val BLACK_MAX_CHANNEL = 31
    private const val MIN_ALPHA = 240
    private const val MAX_WHITE_CHANNEL_SPREAD = 24

    fun detect(reader: PagePixelLineReader): NormalizedCropRect {
        val width = reader.width
        val height = reader.height
        if (width <= 0 || height <= 0) return NormalizedCropRect.NONE
        val samples = IntArray(maxOf(width, height))
        val left = scanSide(reader, samples, horizontal = false, fromStart = true)
        val top = scanSide(reader, samples, horizontal = true, fromStart = true)
        val right = scanSide(reader, samples, horizontal = false, fromStart = false)
        val bottom = scanSide(reader, samples, horizontal = true, fromStart = false)
        if (left == 0 && top == 0 && right == 0 && bottom == 0) return NormalizedCropRect.NONE
        return NormalizedCropRect(
            left = left.toFloat() / width,
            top = top.toFloat() / height,
            right = 1f - right.toFloat() / width,
            bottom = 1f - bottom.toFloat() / height,
        )
    }

    private fun scanSide(
        reader: PagePixelLineReader,
        samples: IntArray,
        horizontal: Boolean,
        fromStart: Boolean,
    ): Int {
        val depth = if (horizontal) reader.height else reader.width
        val lineLength = if (horizontal) reader.width else reader.height
        val maxTrim = (depth * MAX_TRIM_FRACTION).toInt()
        if (maxTrim < MIN_TRIM_PX) return 0

        fun sampleLine(offset: Int): BorderColor? {
            val line = if (fromStart) offset else depth - 1 - offset
            val x = if (horizontal) 0 else line
            val y = if (horizontal) line else 0
            reader.readLine(horizontal, x, y, lineLength, samples)
            return classifyLine(samples, lineLength)
        }

        val border = sampleLine(0) ?: return 0
        var lastBorder = 0
        while (lastBorder < maxTrim) {
            val next = minOf(lastBorder + SAMPLE_STEP_PX, maxTrim)
            if (sampleLine(next) != border) {
                // Refine the transition so a narrow margin does not get rounded away.
                for (offset in lastBorder + 1 until next) {
                    if (sampleLine(offset) != border) return offset.takeIf { it >= MIN_TRIM_PX } ?: 0
                }
                return next.takeIf { it >= MIN_TRIM_PX } ?: 0
            }
            lastBorder = next
        }
        return maxTrim
    }

    private fun classifyLine(pixels: IntArray, length: Int): BorderColor? {
        var white = 0
        var black = 0
        val sampleCount = (length - 1) / SAMPLE_STEP_PX + 1
        // Allow sparse scanner noise while preserving edges with artwork or colored frames.
        val required = sampleCount - sampleCount / 10
        for (index in 0 until length step SAMPLE_STEP_PX) {
            val pixel = pixels[index]
            if ((pixel ushr 24) < MIN_ALPHA) continue
            val red = (pixel ushr 16) and 0xff
            val green = (pixel ushr 8) and 0xff
            val blue = pixel and 0xff
            val darkest = minOf(red, green, blue)
            val lightest = maxOf(red, green, blue)
            if (darkest >= WHITE_MIN_CHANNEL && lightest - darkest <= MAX_WHITE_CHANNEL_SPREAD) white++
            if (lightest <= BLACK_MAX_CHANNEL) black++
        }
        return when {
            white >= required -> BorderColor.WHITE
            black >= required -> BorderColor.BLACK
            else -> null
        }
    }

    private enum class BorderColor { WHITE, BLACK }
}
