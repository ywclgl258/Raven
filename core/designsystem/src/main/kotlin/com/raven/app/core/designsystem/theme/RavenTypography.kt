package com.raven.app.core.designsystem.theme

import android.os.Build
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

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
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = RavenLineHeightStyle,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = 0.sp,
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

/** Returns a copy of this [TextStyle] with `fontFeatureSettings = "tnum"`. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = RAVEN_TABULAR_FONT_FEATURE)

/**
 * Pure Kotlin axis specification for variable-font interpolation (`wght`, `wdth`, optional `opsz`,
 * and optional `slnt`).
 */
@Immutable
data class RavenVariableFontSpec(
    val weight: Int,
    val width: Float = RAVEN_VAR_WIDTH_DEFAULT,
    val opticalSizeSp: Float? = null,
    val slant: Float = 0f,
)

/**
 * Variable font axes (`FontVariation.Settings`) are honored by Android's native Typeface pipeline
 * starting at API 26 (Android 8.0). Older devices cleanly fall back to [FontFamily.SansSerif].
 */
fun supportsVariableFontAxes(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
    sdkInt >= Build.VERSION_CODES.O

/** Clamps all variable font axes into safe, finite ranges. */
fun clampVariableFontSpec(spec: RavenVariableFontSpec): RavenVariableFontSpec {
    val safeWeight = spec.weight.coerceIn(RAVEN_VAR_WEIGHT_MIN, RAVEN_VAR_WEIGHT_MAX)
    val safeWidth = if (spec.width.isFinite()) {
        spec.width.coerceIn(RAVEN_VAR_WIDTH_MIN, RAVEN_VAR_WIDTH_MAX)
    } else {
        RAVEN_VAR_WIDTH_DEFAULT
    }
    val safeOpticalSize = spec.opticalSizeSp?.takeIf { it.isFinite() && it > 0f }
        ?.coerceIn(RAVEN_VAR_OPTICAL_SIZE_MIN_SP, RAVEN_VAR_OPTICAL_SIZE_MAX_SP)
    val safeSlant = if (spec.slant.isFinite()) {
        spec.slant.coerceIn(RAVEN_VAR_SLANT_MIN, RAVEN_VAR_SLANT_MAX)
    } else {
        0f
    }
    return RavenVariableFontSpec(
        weight = safeWeight,
        width = safeWidth,
        opticalSizeSp = safeOpticalSize,
        slant = safeSlant,
    )
}

/** Quantizes a variable font weight to discrete [step] increments inside `100..900`. */
fun quantizeVariableFontWeight(
    weight: Int,
    step: Int = RAVEN_VAR_WEIGHT_QUANTIZE_STEP,
): Int {
    val clamped = weight.coerceIn(RAVEN_VAR_WEIGHT_MIN, RAVEN_VAR_WEIGHT_MAX)
    if (step <= 1) return clamped
    val snapped = ((clamped.toFloat() / step).roundToInt() * step)
    return snapped.coerceIn(RAVEN_VAR_WEIGHT_MIN, RAVEN_VAR_WEIGHT_MAX)
}

/** Quantizes a variable font width percentage to discrete [step] increments inside `75..125`. */
fun quantizeVariableFontWidth(
    width: Float,
    step: Float = RAVEN_VAR_WIDTH_QUANTIZE_STEP,
): Float {
    if (!width.isFinite()) return RAVEN_VAR_WIDTH_DEFAULT
    val clamped = width.coerceIn(RAVEN_VAR_WIDTH_MIN, RAVEN_VAR_WIDTH_MAX)
    if (!step.isFinite() || step <= 0f) return clamped
    val snapped = (clamped / step).roundToInt() * step
    return snapped.coerceIn(RAVEN_VAR_WIDTH_MIN, RAVEN_VAR_WIDTH_MAX)
}

/**
 * Pure Kotlin linear interpolation between two [RavenVariableFontSpec] states with clamping and
 * non-finite input protection.
 */
fun lerpVariableFontSpec(
    start: RavenVariableFontSpec,
    end: RavenVariableFontSpec,
    fraction: Float,
): RavenVariableFontSpec {
    val t = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val s = clampVariableFontSpec(start)
    val e = clampVariableFontSpec(end)
    val weight = (s.weight + (e.weight - s.weight) * t).roundToInt()
    val width = s.width + (e.width - s.width) * t
    val opticalSize = when {
        s.opticalSizeSp != null && e.opticalSizeSp != null ->
            s.opticalSizeSp + (e.opticalSizeSp - s.opticalSizeSp) * t
        s.opticalSizeSp != null -> s.opticalSizeSp
        e.opticalSizeSp != null -> e.opticalSizeSp
        else -> null
    }
    val slant = s.slant + (e.slant - s.slant) * t
    return clampVariableFontSpec(
        RavenVariableFontSpec(
            weight = weight,
            width = width,
            opticalSizeSp = opticalSize,
            slant = slant,
        ),
    )
}

/** Builds Compose [FontVariation.Settings] from a clamped [RavenVariableFontSpec]. */
fun buildRavenFontVariationSettings(spec: RavenVariableFontSpec): FontVariation.Settings {
    val clamped = clampVariableFontSpec(spec)
    val axes = buildList {
        add(FontVariation.weight(clamped.weight))
        add(FontVariation.width(clamped.width))
        clamped.opticalSizeSp?.let { opsz -> add(FontVariation.opticalSizing(opsz.sp)) }
        if (clamped.slant != 0f) {
            add(FontVariation.slant(clamped.slant))
        }
    }
    return FontVariation.Settings(*axes.toTypedArray())
}

/**
 * Resolves a device variable [FontFamily] carrying [FontVariation.Settings] on API 26+, or
 * gracefully degrades to [FontFamily.SansSerif] on older Android versions or unsupported ROMs.
 */
fun resolveRavenVariableFontFamily(
    spec: RavenVariableFontSpec,
    sdkInt: Int = Build.VERSION.SDK_INT,
    deviceFamilyName: String = RAVEN_SYSTEM_VARIABLE_FONT_NAME,
): FontFamily {
    if (!supportsVariableFontAxes(sdkInt) || deviceFamilyName.isBlank()) {
        return FontFamily.SansSerif
    }
    val clamped = clampVariableFontSpec(spec)
    return runCatching {
        FontFamily(
            Font(
                familyName = DeviceFontFamilyName(deviceFamilyName),
                weight = FontWeight(clamped.weight),
                style = FontStyle.Normal,
                variationSettings = buildRavenFontVariationSettings(clamped),
            ),
        )
    }.getOrDefault(FontFamily.SansSerif)
}

/**
 * Applies variable font axes to this [TextStyle], preserving [FontWeight] semantics on all API
 * levels while binding `wght`/`wdth`/`opsz` axes on API 26+ devices that expose a variable font.
 */
fun TextStyle.withRavenVariableAxes(
    spec: RavenVariableFontSpec,
    sdkInt: Int = Build.VERSION.SDK_INT,
    deviceFamilyName: String = RAVEN_SYSTEM_VARIABLE_FONT_NAME,
): TextStyle {
    val clamped = clampVariableFontSpec(spec)
    return copy(
        fontWeight = FontWeight(clamped.weight),
        fontFamily = resolveRavenVariableFontFamily(
            spec = clamped,
            sdkInt = sdkInt,
            deviceFamilyName = deviceFamilyName,
        ),
    )
}

/**
 * Pure Kotlin typographic morph between [start] and [end] [TextStyle]s (e.g. expanded -> collapsed
 * header or resting -> active tab label). Interpolates size, line height, tracking, weight, width,
 * and optical size while quantizing variable axes to prevent cache churn.
 */
fun interpolateRavenTextStyle(
    start: TextStyle,
    end: TextStyle,
    fraction: Float,
    startWidth: Float = RAVEN_VAR_WIDTH_DEFAULT,
    endWidth: Float = RAVEN_VAR_WIDTH_DEFAULT,
    opticalSizing: Boolean = true,
    sdkInt: Int = Build.VERSION.SDK_INT,
): TextStyle {
    val t = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val lerped = lerp(start, end, t)
    val startW = (start.fontWeight ?: FontWeight.Normal).weight
    val endW = (end.fontWeight ?: FontWeight.Normal).weight
    val rawWeight = (startW + (endW - startW) * t).roundToInt()
    val safeStartWidth = if (startWidth.isFinite()) startWidth else RAVEN_VAR_WIDTH_DEFAULT
    val safeEndWidth = if (endWidth.isFinite()) endWidth else RAVEN_VAR_WIDTH_DEFAULT
    val rawWidth = safeStartWidth + (safeEndWidth - safeStartWidth) * t
    val quantizedSpec = RavenVariableFontSpec(
        weight = quantizeVariableFontWeight(rawWeight),
        width = quantizeVariableFontWidth(rawWidth),
        opticalSizeSp = if (opticalSizing && lerped.fontSize.isSp) {
            lerped.fontSize.value
        } else {
            null
        },
    )
    return lerped.withRavenVariableAxes(quantizedSpec, sdkInt = sdkInt)
}

/**
 * Remembers a quantized variable [FontFamily] tuned for system sans-serif with automatic API < 26
 * fallback to [FontFamily.SansSerif].
 */
@Composable
fun rememberRavenVariableFontFamily(
    weight: Int,
    width: Float = RAVEN_VAR_WIDTH_DEFAULT,
    opticalSizeSp: Float? = null,
    deviceFamilyName: String = RAVEN_SYSTEM_VARIABLE_FONT_NAME,
): FontFamily {
    val qWeight = quantizeVariableFontWeight(weight)
    val qWidth = quantizeVariableFontWidth(width)
    val qOptical = opticalSizeSp?.takeIf { it.isFinite() && it > 0f }?.let { (it * 2f).roundToInt() / 2f }
    return remember(qWeight, qWidth, qOptical, deviceFamilyName) {
        resolveRavenVariableFontFamily(
            spec = RavenVariableFontSpec(
                weight = qWeight,
                width = qWidth,
                opticalSizeSp = qOptical,
            ),
            deviceFamilyName = deviceFamilyName,
        )
    }
}

/**
 * Remembers an optically interpolated [TextStyle] between [restStyle] and [emphasizedStyle] with
 * quantized variable-font axis caching.
 */
@Composable
fun rememberRavenInterpolatedTextStyle(
    restStyle: TextStyle,
    emphasizedStyle: TextStyle,
    fraction: Float,
    restWidth: Float = RAVEN_VAR_WIDTH_DEFAULT,
    emphasizedWidth: Float = RAVEN_VAR_WIDTH_DEFAULT,
    opticalSizing: Boolean = true,
): TextStyle {
    val clamped = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    // Quantize fraction into 20 discrete optical steps (~5% granularity) to keep composition light.
    val stepKey = (clamped * 20f).roundToInt()
    return remember(restStyle, emphasizedStyle, stepKey, restWidth, emphasizedWidth, opticalSizing) {
        interpolateRavenTextStyle(
            start = restStyle,
            end = emphasizedStyle,
            fraction = stepKey / 20f,
            startWidth = restWidth,
            endWidth = emphasizedWidth,
            opticalSizing = opticalSizing,
        )
    }
}

/**
 * Remembers a variable-axis emphasis [TextStyle] driven by [emphasisProvider] (`0f..1f`).
 * Uses [derivedStateOf] over quantized weight/width steps so continuous 120fps animations only
 * trigger recomposition when a discrete optical axis step changes.
 */
@Composable
fun rememberRavenEmphasisTextStyle(
    baseStyle: TextStyle,
    emphasisProvider: () -> Float,
    restWeight: FontWeight = baseStyle.fontWeight ?: FontWeight.Medium,
    emphasizedWeight: FontWeight = FontWeight.SemiBold,
    restWidth: Float = RAVEN_VAR_WIDTH_DEFAULT,
    emphasizedWidth: Float = 102f,
    opticalSizing: Boolean = true,
): TextStyle {
    val currentEmphasisProvider by rememberUpdatedState(emphasisProvider)
    val quantizedWeight by remember(restWeight, emphasizedWeight) {
        derivedStateOf {
            val t = currentEmphasisProvider().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
            val raw = (restWeight.weight + (emphasizedWeight.weight - restWeight.weight) * t).roundToInt()
            quantizeVariableFontWeight(raw)
        }
    }
    val quantizedWidth by remember(restWidth, emphasizedWidth) {
        derivedStateOf {
            val t = currentEmphasisProvider().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
            quantizeVariableFontWidth(restWidth + (emphasizedWidth - restWidth) * t)
        }
    }
    val opticalSize = if (opticalSizing && baseStyle.fontSize.isSp) baseStyle.fontSize.value else null
    val family = rememberRavenVariableFontFamily(
        weight = quantizedWeight,
        width = quantizedWidth,
        opticalSizeSp = opticalSize,
    )
    return remember(baseStyle, quantizedWeight, family) {
        baseStyle.copy(
            fontWeight = FontWeight(quantizedWeight),
            fontFamily = family,
        )
    }
}

/**
 * Static-float convenience overload of [rememberRavenEmphasisTextStyle].
 */
@Composable
fun rememberRavenEmphasisTextStyle(
    baseStyle: TextStyle,
    emphasis: Float,
    restWeight: FontWeight = baseStyle.fontWeight ?: FontWeight.Medium,
    emphasizedWeight: FontWeight = FontWeight.SemiBold,
    restWidth: Float = RAVEN_VAR_WIDTH_DEFAULT,
    emphasizedWidth: Float = 102f,
    opticalSizing: Boolean = true,
): TextStyle = rememberRavenEmphasisTextStyle(
    baseStyle = baseStyle,
    emphasisProvider = { emphasis },
    restWeight = restWeight,
    emphasizedWeight = emphasizedWeight,
    restWidth = restWidth,
    emphasizedWidth = emphasizedWidth,
    opticalSizing = opticalSizing,
)
