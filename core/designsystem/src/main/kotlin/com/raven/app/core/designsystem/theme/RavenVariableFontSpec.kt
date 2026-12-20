package com.raven.app.core.designsystem.theme

import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.R
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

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

private const val VARIABLE_FONT_CACHE_CAP: Int = 96
private val harmonyVariableFontCache = ConcurrentHashMap<RavenVariableFontSpec, FontFamily>(32)

/**
 * Resolves a quantized variable [FontFamily] bound to bundled `HarmonyOS Sans SC`
 * ([R.font.harmonyos_sans_sc]) on API 26+ by default, or an explicit [deviceFamilyName] when
 * overridden; gracefully degrades to [FontFamily.SansSerif] on API < 26 or blank family names.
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
    if (deviceFamilyName == RAVEN_SYSTEM_VARIABLE_FONT_NAME) {
        harmonyVariableFontCache[clamped]?.let { return it }
        val resolved = runCatching {
            FontFamily(
                Font(
                    resId = R.font.harmonyos_sans_sc,
                    weight = FontWeight(clamped.weight),
                    style = FontStyle.Normal,
                    variationSettings = buildRavenFontVariationSettings(clamped),
                ),
            )
        }.getOrDefault(RavenFontFamily)
        if (harmonyVariableFontCache.size >= VARIABLE_FONT_CACHE_CAP) {
            harmonyVariableFontCache.clear()
        }
        harmonyVariableFontCache[clamped] = resolved
        return resolved
    }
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
