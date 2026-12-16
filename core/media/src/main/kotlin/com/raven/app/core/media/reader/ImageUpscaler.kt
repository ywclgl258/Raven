package com.raven.app.core.media.reader

import com.raven.app.core.model.ImageUpscaleMode
import kotlin.math.sqrt

/** Bound the output and all intermediate work, even for the higher 4× setting. */
internal fun upscaleOutputPixelBudget(decodePixelBudget: Long, mode: ImageUpscaleMode, isLowRamDevice: Boolean): Long {
    if (!mode.isEnabled) return decodePixelBudget
    val ceiling = if (isLowRamDevice) 6_000_000L else 16_000_000L
    return minOf(decodePixelBudget.coerceAtLeast(1_000_000L) * mode.factor, ceiling)
}

/** Fit the input before inference, since PixelShuffle always emits exactly scale² pixels per input. */
internal fun quickSrInputSize(width: Int, height: Int, scale: Int, maxOutputPixels: Long): Pair<Int, Int>? {
    if (scale != 2 && scale != 4) return null
    val pixels = width.toLong() * height
    if (pixels !in 1..4_000_000L || maxOutputPixels <= pixels) return null
    val budget = minOf(1_200_000L, maxOutputPixels / (scale * scale))
    if (budget <= 0L) return null
    val ratio = minOf(1.0, sqrt(budget.toDouble() / pixels), 16_384.0 / scale / maxOf(width, height))
    val w = (width * ratio).toInt()
    val h = (height * ratio).toInt()
    if (w <= 0 || h <= 0 || w * scale <= width || h * scale <= height) return null
    return w to h
}
