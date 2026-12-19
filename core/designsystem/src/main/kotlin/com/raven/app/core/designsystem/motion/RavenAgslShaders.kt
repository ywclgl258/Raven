package com.raven.app.core.designsystem.motion

import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

/** Minimum Android SDK supporting AGSL [RuntimeShader] (Android 13 / API 33). */
const val RAVEN_AGSL_MIN_SDK: Int = Build.VERSION_CODES.TIRAMISU

/** Default subtle cinema film-grain amplitude for OLED anti-banding on HarmonyOS Dark backdrops. */
const val RAVEN_FILM_GRAIN_DEFAULT: Float = 0.022f

/** Hard ceiling for film-grain amplitude so pure OLED blacks remain clean and quiet. */
const val RAVEN_FILM_GRAIN_MAX: Float = 0.06f

/** Default peak alpha for optional AGSL specular shimmer border overlays. */
const val RAVEN_BORDER_SWEEP_DEFAULT_ALPHA: Float = 0.24f

/** Hard ceiling for optional AGSL shimmer border alpha. */
const val RAVEN_BORDER_SWEEP_MAX_ALPHA: Float = 0.36f

internal const val RAVEN_FLUID_GLOW_RADIUS_MIN: Float = 0.10f
internal const val RAVEN_FLUID_GLOW_RADIUS_MAX: Float = 1.50f
internal const val RAVEN_FLUID_GLOW_RADIUS_DEFAULT: Float = 0.62f
internal const val RAVEN_SHADER_TIME_WRAP_SECONDS: Float = 3600f

/**
 * Returns `true` when GPU-accelerated AGSL [RuntimeShader] effects may run:
 * requires Android 13 (API 33)+ and `reduceTransparency == false`.
 */
fun supportsAgslShaders(
    sdkInt: Int = Build.VERSION.SDK_INT,
    reduceTransparency: Boolean = false,
): Boolean = !reduceTransparency && sdkInt >= RAVEN_AGSL_MIN_SDK

/** Clamps film-grain intensity safely into `0f..RAVEN_FILM_GRAIN_MAX`. */
fun clampFilmGrainIntensity(intensity: Float): Float {
    if (!intensity.isFinite()) return 0f
    return intensity.coerceIn(0f, RAVEN_FILM_GRAIN_MAX)
}

/** Clamps optional shimmer-border peak alpha safely into `0f..RAVEN_BORDER_SWEEP_MAX_ALPHA`. */
fun clampBorderGlowAlpha(alpha: Float): Float {
    if (!alpha.isFinite()) return 0f
    return alpha.coerceIn(0f, RAVEN_BORDER_SWEEP_MAX_ALPHA)
}

/** Clamps normalized fluid-glow radius fraction into `0.10f..1.50f`. */
fun clampFluidGlowRadiusFraction(fraction: Float): Float {
    if (!fraction.isFinite()) return RAVEN_FLUID_GLOW_RADIUS_DEFAULT
    return fraction.coerceIn(RAVEN_FLUID_GLOW_RADIUS_MIN, RAVEN_FLUID_GLOW_RADIUS_MAX)
}

/**
 * Wraps elapsed shader time into `[0f, RAVEN_SHADER_TIME_WRAP_SECONDS)` so GPU mediump
 * trigonometry stays precise during long app sessions. Non-finite inputs yield `0f`.
 */
fun normalizeShaderTime(timeSeconds: Float): Float {
    if (!timeSeconds.isFinite()) return 0f
    val period = RAVEN_SHADER_TIME_WRAP_SECONDS
    val wrapped = ((timeSeconds % period) + period) % period
    return if (wrapped >= period) 0f else wrapped
}

/** Sanitized uniform bundle for [RavenFluidGlowShader]. */
@Immutable
data class RavenFluidGlowUniforms(
    val width: Float,
    val height: Float,
    val timeSeconds: Float,
    val centerX: Float,
    val centerY: Float,
    val radiusFraction: Float,
    val glowAlpha: Float,
    val grainIntensity: Float,
    val glowColor: Color,
    val counterColor: Color,
)

/** Clamps and sanitizes all parameters for the HarmonyOS Dark × HarmonyOS Brand fluid glow shader. */
fun resolveFluidGlowUniforms(
    width: Float,
    height: Float,
    timeSeconds: Float,
    center: Offset = Offset(0.5f, 0.28f),
    radiusFraction: Float = RAVEN_FLUID_GLOW_RADIUS_DEFAULT,
    glowAlpha: Float = 0.14f,
    grainIntensity: Float = RAVEN_FILM_GRAIN_DEFAULT,
    glowColor: Color = RavenColors.Crimson,
    counterColor: Color = RavenColors.InkPrimary,
): RavenFluidGlowUniforms = RavenFluidGlowUniforms(
    width = if (width.isFinite()) width.coerceAtLeast(1f) else 1f,
    height = if (height.isFinite()) height.coerceAtLeast(1f) else 1f,
    timeSeconds = normalizeShaderTime(timeSeconds),
    centerX = if (center.x.isFinite()) center.x.coerceIn(0f, 1f) else 0.5f,
    centerY = if (center.y.isFinite()) center.y.coerceIn(0f, 1f) else 0.28f,
    radiusFraction = clampFluidGlowRadiusFraction(radiusFraction),
    glowAlpha = RavenMotion.clampAmbientGlowAlpha(glowAlpha),
    grainIntensity = clampFilmGrainIntensity(grainIntensity),
    glowColor = glowColor,
    counterColor = counterColor,
)

/** Sanitized uniform bundle for [RavenShimmerBorderShader]. */
@Immutable
data class RavenShimmerBorderUniforms(
    val width: Float,
    val height: Float,
    val timeSeconds: Float,
    val peakAlpha: Float,
    val baseColor: Color,
    val accentColor: Color,
)

/** Clamps and sanitizes all parameters for the optional AGSL micro-shimmer border shader. */
fun resolveShimmerBorderUniforms(
    width: Float,
    height: Float,
    timeSeconds: Float,
    peakAlpha: Float = RAVEN_BORDER_SWEEP_DEFAULT_ALPHA,
    baseColor: Color = RavenColors.InkPrimary,
    accentColor: Color = RavenColors.Crimson,
): RavenShimmerBorderUniforms = RavenShimmerBorderUniforms(
    width = if (width.isFinite()) width.coerceAtLeast(1f) else 1f,
    height = if (height.isFinite()) height.coerceAtLeast(1f) else 1f,
    timeSeconds = normalizeShaderTime(timeSeconds),
    peakAlpha = clampBorderGlowAlpha(peakAlpha),
    baseColor = baseColor,
    accentColor = accentColor,
)
