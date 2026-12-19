package com.raven.app.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.R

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
 * HarmonyOS Sans SC (鸿蒙黑体) variable font bundled unmodified from the official font package.
 * Nine weights (Thin..Black) are mapped onto the single variable font file; license lives at
 * `core/designsystem/licenses/HarmonyOS-Sans-LICENSE.txt`.
 */
val RavenFontFamily: FontFamily = FontFamily(
    Font(R.font.harmonyos_sans_sc, weight = FontWeight.Thin),
    Font(R.font.harmonyos_sans_sc, weight = FontWeight.ExtraLight),
    Font(R.font.harmonyos_sans_sc, weight = FontWeight.Light),
    Font(R.font.harmonyos_sans_sc, weight = FontWeight.Normal),
    Font(R.font.harmonyos_sans_sc, weight = FontWeight.Medium),
    Font(R.font.harmonyos_sans_sc, weight = FontWeight.SemiBold),
    Font(R.font.harmonyos_sans_sc, weight = FontWeight.Bold),
    Font(R.font.harmonyos_sans_sc, weight = FontWeight.ExtraBold),
    Font(R.font.harmonyos_sans_sc, weight = FontWeight.Black),
)

/**
 * HarmonyOS Design typography scale (phone column):
 * Display 56/48/38 Light · Title 30/24/20 Bold · Subtitle 18/16/14 Medium ·
 * Body 16 Medium / 14·12 Regular · Caption 12/10 Medium, neutral tracking `0sp`.
 */
val RavenTypography: Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Light,
        fontSize = 56.sp,
        lineHeight = 66.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    displayMedium = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Light,
        fontSize = 48.sp,
        lineHeight = 57.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    displaySmall = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Light,
        fontSize = 38.sp,
        lineHeight = 46.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    headlineLarge = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 38.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    headlineMedium = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 31.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    headlineSmall = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    titleLarge = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    titleMedium = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    titleSmall = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    bodyLarge = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    bodyMedium = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    bodySmall = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    labelLarge = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    labelMedium = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    labelSmall = TextStyle(
        fontFamily = RavenFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.sp,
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

/** Returns an emphasised copy of this style for optical pairing (Bold → ExtraBold, else SemiBold). */
fun TextStyle.ravenEmphasized(): TextStyle = copy(
    fontWeight = when (fontWeight) {
        FontWeight.SemiBold, FontWeight.Bold -> FontWeight.ExtraBold
        else -> FontWeight.SemiBold
    },
)

/** Returns a copy of this [TextStyle] with `fontFeatureSettings = "tnum"`. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = RAVEN_TABULAR_FONT_FEATURE)
