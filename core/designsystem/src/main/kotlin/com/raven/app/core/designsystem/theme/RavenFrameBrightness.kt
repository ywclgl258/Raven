package com.raven.app.core.designsystem.theme

/** Frame average luminance at or above this threshold counts as a bright backdrop for Clear glass. */
const val RAVEN_BRIGHT_FRAME_LUMINANCE_THRESHOLD: Float = 0.62f

/** 35% dimming layer applied by Clear glass over bright artwork, paper pages or video frames. */
const val RAVEN_BRIGHT_BACKDROP_DIM_ALPHA: Float = 0.35f

/** Estimates average frame luminance (0f..1f) from ARGB pixels using Rec. 709 weights. */
fun estimateFrameLuminance(argbPixels: IntArray): Float {
    if (argbPixels.isEmpty()) return 0f
    var sum = 0.0
    argbPixels.forEach { argb ->
        val red = (argb shr 16) and 0xFF
        val green = (argb shr 8) and 0xFF
        val blue = argb and 0xFF
        sum += 0.2126 * red + 0.7152 * green + 0.0722 * blue
    }
    return (sum / (argbPixels.size * 255.0)).toFloat().coerceIn(0f, 1f)
}

/** Returns true when [luminance] should activate the Clear glass bright-backdrop dimming layer. */
fun isBrightFrameLuminance(luminance: Float): Boolean =
    luminance.isFinite() && luminance >= RAVEN_BRIGHT_FRAME_LUMINANCE_THRESHOLD