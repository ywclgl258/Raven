package com.raven.app.core.designsystem.motion

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.ShaderBrush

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
