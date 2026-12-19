package com.raven.app.shared.designsystem.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.pow

/**
 * Pure-Kotlin WCAG 2.1 luminance, alpha compositing, and contrast ratio helpers
 * shared across Android, Windows, and contract tests.
 */
fun computeRelativeLuminance(color: Color): Double {
    fun linearize(channel: Double): Double =
        if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

    val r = linearize(color.red.toDouble().coerceIn(0.0, 1.0))
    val g = linearize(color.green.toDouble().coerceIn(0.0, 1.0))
    val b = linearize(color.blue.toDouble().coerceIn(0.0, 1.0))
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

/** Alpha-composites [foreground] over an opaque [background] using Porter-Duff SrcOver. */
fun compositeOver(foreground: Color, background: Color): Color {
    val srcA = foreground.alpha.coerceIn(0f, 1f)
    val dstA = background.alpha.coerceIn(0f, 1f)
    val outA = srcA + dstA * (1f - srcA)
    if (outA <= 0f) return Color.Transparent
    return Color(
        red = (foreground.red * srcA + background.red * dstA * (1f - srcA)) / outA,
        green = (foreground.green * srcA + background.green * dstA * (1f - srcA)) / outA,
        blue = (foreground.blue * srcA + background.blue * dstA * (1f - srcA)) / outA,
        alpha = outA,
    )
}

/**
 * Computes WCAG 2.1 contrast ratio (`1.0..21.0`) between [foreground] and [background].
 * Translucent foregrounds are composited over [background] first so semi-transparent HarmonyOS
 * ink/stroke tokens (`#E5FFFFFF`, `#99FFFFFF`, `#80FFFFFF`, `#66FFFFFF`) are checked accurately.
 */
fun computeWcagContrastRatio(foreground: Color, background: Color): Float {
    val effectiveFg = if (foreground.alpha < 1f) compositeOver(foreground, background) else foreground
    val l1 = computeRelativeLuminance(effectiveFg)
    val l2 = computeRelativeLuminance(background)
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return ((lighter + 0.05) / (darker + 0.05)).toFloat()
}
