package com.raven.app.core.media.reader

import android.graphics.Bitmap
import com.raven.app.core.model.ImageUpscaleMode
import kotlin.math.roundToInt
import kotlin.math.sqrt

interface ImageUpscaler {
    fun upscale(source: Bitmap, mode: ImageUpscaleMode, maxOutputPixels: Long): Bitmap
}

internal const val DEFAULT_UPSCALE_MAX_EDGE_PX: Int = 4096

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
    val maxLongEdge = maxOf(rawW, rawH)
    var scaleDown = if (maxLongEdge > maxEdgePx) maxEdgePx.toDouble() / maxLongEdge else 1.0
    val pixelsAfterEdge = rawW * rawH * scaleDown * scaleDown
    if (pixelsAfterEdge > maxOutputPixels.toDouble()) {
        scaleDown *= sqrt(maxOutputPixels.toDouble() / pixelsAfterEdge)
    }
    val dstW = (rawW * scaleDown).roundToInt().coerceAtLeast(srcWidth)
    val dstH = (rawH * scaleDown).roundToInt().coerceAtLeast(srcHeight)
    return if (dstW.toLong() * dstH.toLong() > maxOutputPixels && srcWidth.toLong() * srcHeight.toLong() <= maxOutputPixels) {
        srcWidth to srcHeight
    } else {
        dstW to dstH
    }
}

internal fun upscaleOutputPixelBudget(decodePixelBudget: Long, mode: ImageUpscaleMode, isLowRamDevice: Boolean): Long {
    if (!mode.isEnabled) return decodePixelBudget
    val ceiling = if (isLowRamDevice) 6_000_000L else 16_000_000L
    return minOf(decodePixelBudget.coerceAtLeast(1_000_000L) * 2L, ceiling)
}
