package com.raven.app.core.media.reader

import android.graphics.Bitmap
import com.raven.app.core.model.ImageUpscaleMode
import kotlin.math.sqrt

interface ImageUpscaler {
    fun upscale(source: Bitmap, mode: ImageUpscaleMode, maxOutputPixels: Long): Bitmap
}

internal const val DEFAULT_UPSCALE_MAX_EDGE_PX: Int = 8192

internal fun computeUpscaleTargetSize(
    srcWidth: Int,
    srcHeight: Int,
    factor: Int,
    maxOutputPixels: Long,
    maxEdgePx: Int = DEFAULT_UPSCALE_MAX_EDGE_PX,
): Pair<Int, Int> {
    if (srcWidth <= 0 || srcHeight <= 0 || factor <= 1 || maxOutputPixels <= 0L || maxEdgePx <= 0) {
        return srcWidth to srcHeight
    }
    val rawW = srcWidth.toDouble() * factor
    val rawH = srcHeight.toDouble() * factor
    var scale = 1.0
    val longEdge = maxOf(rawW, rawH)
    if (longEdge > maxEdgePx) scale = maxEdgePx / longEdge
    val scaledPixels = rawW * rawH * scale * scale
    if (scaledPixels > maxOutputPixels) {
        scale *= sqrt(maxOutputPixels / scaledPixels)
    }
    val dstW = (rawW * scale).toInt()
    val dstH = (rawH * scale).toInt()
    // Only a uniform result that grows both axes is valid; clamping one axis alone would
    // squash long webtoon strips.
    return if (dstW > srcWidth && dstH > srcHeight) dstW to dstH else srcWidth to srcHeight
}

internal fun upscaleOutputPixelBudget(decodePixelBudget: Long, mode: ImageUpscaleMode, isLowRamDevice: Boolean): Long {
    if (!mode.isEnabled) return decodePixelBudget
    val ceiling = if (isLowRamDevice) 6_000_000L else 16_000_000L
    return minOf(decodePixelBudget.coerceAtLeast(1_000_000L) * 2L, ceiling)
}
