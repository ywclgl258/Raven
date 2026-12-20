package com.raven.app.core.designsystem.theme

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.lerp
import kotlin.math.roundToInt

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
 * Remembers a quantized variable [FontFamily] bound to bundled `HarmonyOS Sans SC` on API 26+
 * with automatic API < 26 fallback to [FontFamily.SansSerif].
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
