package com.raven.app.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Tabular numeral font feature setting (`tnum`) preventing layout jitter on live durations,
 * page counters, view counts, byte sizes, and gesture HUD values.
 */
const val RAVEN_TABULAR_FONT_FEATURE: String = "tnum"

/** Default Android system sans-serif family queried for variable font axis support. */
const val RAVEN_SYSTEM_VARIABLE_FONT_NAME: String = "sans-serif"

/** Valid optical weight axis (`wght`) bounds for Raven variable typography. */
const val RAVEN_VAR_WEIGHT_MIN: Int = 100
const val RAVEN_VAR_WEIGHT_MAX: Int = 900

/** Valid width axis (`wdth`, percent) bounds for Raven variable typography. */
const val RAVEN_VAR_WIDTH_MIN: Float = 75f
const val RAVEN_VAR_WIDTH_MAX: Float = 125f
const val RAVEN_VAR_WIDTH_DEFAULT: Float = 100f

/** Valid optical size axis (`opsz`, sp) bounds for Raven variable typography. */
const val RAVEN_VAR_OPTICAL_SIZE_MIN_SP: Float = 8f
const val RAVEN_VAR_OPTICAL_SIZE_MAX_SP: Float = 144f

/** Valid slant axis (`slnt`, degrees) bounds for Raven variable typography. */
const val RAVEN_VAR_SLANT_MIN: Float = -12f
const val RAVEN_VAR_SLANT_MAX: Float = 0f

/**
 * Quantization steps used during animated variable-font interpolation so Compose caches a compact
 * set of [FontFamily] instances instead of thrashing native Typeface caches at 120fps.
 */
const val RAVEN_VAR_WEIGHT_QUANTIZE_STEP: Int = 25
const val RAVEN_VAR_WIDTH_QUANTIZE_STEP: Float = 1f

/**
 * Optical vertical centering across mixed CJK/Latin glyphs without trimming ascenders or
 * descenders at 100%–200% font scale.
 */
val RavenLineHeightStyle: LineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

/**
 * HarmonyOS readable typographic hierarchy on system sans-serif (`FontFamily.SansSerif`),
 * tuned for OLED CJK/Latin readability, balanced line-height rhythm (`1.15x..1.44x`),
 * and 200% font-scale resilience.
 * Uses neutral tracking (`0.sp`, `-0.8.sp` on hero display) rather than tight negative compression.
 */
val RavenTypography: Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 40.sp,
        lineHeight = 46.sp,
        letterSpacing = (-0.8).sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    displayMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.4).sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.35).sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.25).sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.15).sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 23.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.05.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.05.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
)

/**
 * Default tabular-numeral [TextStyle] (`tnum`) for badges, timestamps, page counters, and telemetry.
 */
val RavenTabularTextStyle: TextStyle = RavenTypography.labelMedium.copy(
    fontFeatureSettings = RAVEN_TABULAR_FONT_FEATURE,
)

/** Max readable line width for long-form copy (approx. `65ch`, `640dp`). */
val RAVEN_LONGFORM_MAX_WIDTH: androidx.compose.ui.unit.Dp = 640.dp

/** Returns an emphasised (`Bold`/`ExtraBold`) copy of this style for optical pairing. */
fun TextStyle.ravenEmphasized(): TextStyle = copy(
    fontWeight = when (fontWeight) {
        FontWeight.SemiBold, FontWeight.Bold -> FontWeight.ExtraBold
        else -> FontWeight.SemiBold
    },
)

/** Returns a copy of this [TextStyle] with `fontFeatureSettings = "tnum"`. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = RAVEN_TABULAR_FONT_FEATURE)
