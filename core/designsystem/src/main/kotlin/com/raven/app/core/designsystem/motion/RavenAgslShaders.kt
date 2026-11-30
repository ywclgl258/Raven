package com.raven.app.core.designsystem.motion

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

/** Minimum Android SDK supporting AGSL [RuntimeShader] (Android 13 / API 33). */
const val RAVEN_AGSL_MIN_SDK: Int = Build.VERSION_CODES.TIRAMISU

/** Default subtle cinema film-grain amplitude for OLED anti-banding on Dark Obsidian backdrops. */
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

/** Clamps and sanitizes all parameters for the Dark Obsidian × Raven Crimson fluid glow shader. */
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

/**
 * AGSL program for Dark Obsidian × Raven Crimson low-saturation diffuse fluid halo with subtle
 * interleaved gradient noise film grain (prevents 8-bit OLED banding).
 *
 * Outputs premultiplied `half4` strictly bounded to the Raven ambient glow budget (`<= 0.18`).
 */
internal const val RAVEN_FLUID_GLOW_AGSL: String = """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uCenter;
uniform float uRadius;
uniform float uGlowAlpha;
uniform float uGrainIntensity;
uniform float4 uGlowColor;
uniform float4 uCounterColor;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float maxDim = max(res.x, res.y);
    float2 p = (fragCoord - uCenter * res) / maxDim;

    // Slow domain-warped organic fluid drift (~7s breathing period).
    float slowT = uTime * 0.42;
    float breatheWave = sin(uTime * 0.8975979);
    float2 warp = float2(
        sin(p.y * 2.8 + slowT) * 0.055 + cos(p.x * 2.1 - slowT * 0.73) * 0.035,
        cos(p.x * 2.5 - slowT * 0.85) * 0.055 + sin(p.y * 1.9 + slowT * 0.61) * 0.035
    );

    float r = max(uRadius, 0.1) * (0.97 + 0.05 * breatheWave);
    float rSq = max(r * r, 0.01);

    float distPrimary = length(p + warp);
    float primary = exp(-(distPrimary * distPrimary) / (rSq * 0.46)) * (0.82 + 0.18 * breatheWave);

    float2 lobeOffset = float2(0.14 * cos(slowT * 0.67), 0.10 * sin(slowT * 0.53));
    float distLobe = length(p - lobeOffset + warp * 0.65);
    float secondary = exp(-(distLobe * distLobe) / (rSq * 0.68)) * 0.36;

    // Subtle neutral counter-glow lower in the frame for OLED spatial depth.
    float2 counterCenter = float2(1.0 - uCenter.x * 0.6, 0.86);
    float2 pc = (fragCoord - counterCenter * res) / maxDim;
    float rc = r * 0.70;
    float counter = exp(-(dot(pc, pc)) / max(rc * rc * 0.45, 0.004)) * 0.052;

    float cappedAlpha = clamp(uGlowAlpha, 0.0, 0.18);
    float glowWeight = clamp((primary * 0.84 + secondary * 0.34) * cappedAlpha, 0.0, 0.18);

    float3 rgb = uGlowColor.rgb * glowWeight + uCounterColor.rgb * counter;
    float outAlpha = clamp(glowWeight + counter, 0.0, 0.22);

    // Spatial Interleaved Gradient Noise (IGN) film grain for smooth OLED dark transitions.
    float ign = fract(52.9829189 * fract(dot(floor(fragCoord), float2(0.06711056, 0.00583715))));
    float grainMask = smoothstep(0.0, 0.04, outAlpha) * 0.85 + 0.15;
    float grainDelta = (ign - 0.5) * clamp(uGrainIntensity, 0.0, 0.06) * grainMask;

    float finalAlpha = clamp(outAlpha + max(grainDelta, 0.0), 0.0, 0.24);
    float3 finalRgb = clamp(rgb + uCounterColor.rgb * grainDelta, float3(0.0), float3(finalAlpha));
    return half4(finalRgb, finalAlpha);
}
"""

/**
 * Optional AGSL program for a soft specular micro-glow border sweep (top rim highlight plus
 * slow traveling Raven Crimson glint). Outputs premultiplied `half4`.
 */
internal const val RAVEN_SHIMMER_BORDER_AGSL: String = """
uniform float2 uResolution;
uniform float uTime;
uniform float uPeakAlpha;
uniform float4 uBaseColor;
uniform float4 uAccentColor;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float2 centered = uv - float2(0.5, 0.5);

    float angle = atan(centered.y, centered.x + 1e-5);
    float sweep = 0.5 + 0.5 * cos(angle - uTime * 0.85);
    float focusedSweep = sweep * sweep * sweep;

    // Gentle top specular bias matching Apple HIG / HarmonyOS rim lighting.
    float topRim = smoothstep(0.75, 0.0, uv.y) * 0.55;
    float cappedPeak = clamp(uPeakAlpha, 0.0, 0.36);

    float baseWeight = (0.18 + topRim * 0.55) * cappedPeak;
    float accentWeight = focusedSweep * 0.62 * cappedPeak;

    float outAlpha = clamp(baseWeight + accentWeight, 0.0, cappedPeak);
    float3 rgb = uBaseColor.rgb * baseWeight + uAccentColor.rgb * accentWeight;
    float3 clampedRgb = clamp(rgb, float3(0.0), float3(outAlpha));
    return half4(clampedRgb, outAlpha);
}
"""

/**
 * Stateful holder for a compiled API 33+ AGSL fluid-glow [RuntimeShader] and its reusable
 * [ShaderBrush]. Update uniforms in draw scope via [updateUniforms] without reallocating.
 */
class RavenFluidGlowShader private constructor(
    private val runtimeShader: Any,
    val brush: ShaderBrush,
) {
    /** Pushes sanitized [uniforms] into the underlying GPU [RuntimeShader]. */
    fun updateUniforms(uniforms: RavenFluidGlowUniforms) {
        if (Build.VERSION.SDK_INT >= RAVEN_AGSL_MIN_SDK) {
            Api33AgslBridge.updateFluidGlow(runtimeShader, uniforms)
        }
    }

    internal companion object {
        fun createOrNull(
            sdkInt: Int = Build.VERSION.SDK_INT,
            reduceTransparency: Boolean = false,
        ): RavenFluidGlowShader? {
            if (!supportsAgslShaders(sdkInt = sdkInt, reduceTransparency = reduceTransparency)) {
                return null
            }
            if (Build.VERSION.SDK_INT < RAVEN_AGSL_MIN_SDK) {
                return null
            }
            return runCatching {
                val pair = Api33AgslBridge.compile(RAVEN_FLUID_GLOW_AGSL)
                RavenFluidGlowShader(runtimeShader = pair.first, brush = pair.second)
            }.getOrNull()
        }
    }
}

/**
 * Stateful holder for a compiled API 33+ AGSL micro-shimmer border [RuntimeShader] and its
 * reusable [ShaderBrush].
 */
class RavenShimmerBorderShader private constructor(
    private val runtimeShader: Any,
    val brush: ShaderBrush,
) {
    /** Pushes sanitized [uniforms] into the underlying GPU [RuntimeShader]. */
    fun updateUniforms(uniforms: RavenShimmerBorderUniforms) {
        if (Build.VERSION.SDK_INT >= RAVEN_AGSL_MIN_SDK) {
            Api33AgslBridge.updateShimmerBorder(runtimeShader, uniforms)
        }
    }

    internal companion object {
        fun createOrNull(
            sdkInt: Int = Build.VERSION.SDK_INT,
            reduceTransparency: Boolean = false,
        ): RavenShimmerBorderShader? {
            if (!supportsAgslShaders(sdkInt = sdkInt, reduceTransparency = reduceTransparency)) {
                return null
            }
            if (Build.VERSION.SDK_INT < RAVEN_AGSL_MIN_SDK) {
                return null
            }
            return runCatching {
                val pair = Api33AgslBridge.compile(RAVEN_SHIMMER_BORDER_AGSL)
                RavenShimmerBorderShader(runtimeShader = pair.first, brush = pair.second)
            }.getOrNull()
        }
    }
}

/**
 * Creates a reusable [RavenFluidGlowShader] on API 33+ when [reduceTransparency] is `false`.
 * Safely returns `null` below API 33, under reduced transparency, or if shader compilation fails.
 */
fun createRavenFluidGlowShader(
    sdkInt: Int = Build.VERSION.SDK_INT,
    reduceTransparency: Boolean = false,
): RavenFluidGlowShader? = RavenFluidGlowShader.createOrNull(
    sdkInt = sdkInt,
    reduceTransparency = reduceTransparency,
)

/**
 * Creates a reusable [RavenShimmerBorderShader] on API 33+ when [reduceTransparency] is `false`.
 * Safely returns `null` below API 33, under reduced transparency, or if shader compilation fails.
 */
fun createRavenShimmerBorderShader(
    sdkInt: Int = Build.VERSION.SDK_INT,
    reduceTransparency: Boolean = false,
): RavenShimmerBorderShader? = RavenShimmerBorderShader.createOrNull(
    sdkInt = sdkInt,
    reduceTransparency = reduceTransparency,
)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object Api33AgslBridge {
    fun compile(agslSource: String): Pair<RuntimeShader, ShaderBrush> {
        val shader = RuntimeShader(agslSource)
        return shader to ShaderBrush(shader)
    }

    fun updateFluidGlow(shaderRef: Any, uniforms: RavenFluidGlowUniforms) {
        val shader = shaderRef as? RuntimeShader ?: return
        shader.setFloatUniform("uResolution", uniforms.width, uniforms.height)
        shader.setFloatUniform("uTime", uniforms.timeSeconds)
        shader.setFloatUniform("uCenter", uniforms.centerX, uniforms.centerY)
        shader.setFloatUniform("uRadius", uniforms.radiusFraction)
        shader.setFloatUniform("uGlowAlpha", uniforms.glowAlpha)
        shader.setFloatUniform("uGrainIntensity", uniforms.grainIntensity)
        shader.setFloatUniform(
            "uGlowColor",
            uniforms.glowColor.red,
            uniforms.glowColor.green,
            uniforms.glowColor.blue,
            uniforms.glowColor.alpha,
        )
        shader.setFloatUniform(
            "uCounterColor",
            uniforms.counterColor.red,
            uniforms.counterColor.green,
            uniforms.counterColor.blue,
            uniforms.counterColor.alpha,
        )
    }

    fun updateShimmerBorder(shaderRef: Any, uniforms: RavenShimmerBorderUniforms) {
        val shader = shaderRef as? RuntimeShader ?: return
        shader.setFloatUniform("uResolution", uniforms.width, uniforms.height)
        shader.setFloatUniform("uTime", uniforms.timeSeconds)
        shader.setFloatUniform("uPeakAlpha", uniforms.peakAlpha)
        shader.setFloatUniform(
            "uBaseColor",
            uniforms.baseColor.red,
            uniforms.baseColor.green,
            uniforms.baseColor.blue,
            uniforms.baseColor.alpha,
        )
        shader.setFloatUniform(
            "uAccentColor",
            uniforms.accentColor.red,
            uniforms.accentColor.green,
            uniforms.accentColor.blue,
            uniforms.accentColor.alpha,
        )
    }
}
