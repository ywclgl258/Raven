package com.raven.app.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.abs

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
 * Harmonizes any cover tint for Raven's HarmonyOS Dark `#09090B` canvas using HCT perceptual Tone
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
