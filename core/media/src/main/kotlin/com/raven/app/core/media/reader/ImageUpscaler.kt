package com.raven.app.core.media.reader

import com.raven.app.core.model.ImageUpscaleMode

/**
 * Pixel budget for an upscaled decode: the source budget doubled, capped so a low-RAM device
 * never allocates an oversized bitmap.
 */
internal fun upscaleOutputPixelBudget(decodePixelBudget: Long, mode: ImageUpscaleMode, isLowRamDevice: Boolean): Long {
    if (!mode.isEnabled) return decodePixelBudget
    val ceiling = if (isLowRamDevice) 6_000_000L else 16_000_000L
    return minOf(decodePixelBudget.coerceAtLeast(1_000_000L) * 2L, ceiling)
}
