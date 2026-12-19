package com.raven.app.shared.designsystem.theme

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import kotlin.math.roundToInt

/**
 * Android optical renderer:
 * - API 33+: AGSL [RuntimeShader] edge refraction chained with Gaussian blur.
 * - API 31–32: cached native [AndroidRenderEffect.createBlurEffect].
 * - API 24–30 or reduced transparency: returns `null` for translucent/opaque fallback.
 */
actual class PlatformOpticalRenderer actual constructor(
    private val reduceTransparency: Boolean,
) {
    actual val supportsRuntimeShader: Boolean
        get() = !reduceTransparency &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            compiledShader != null

    actual val supportsNativeBlur: Boolean
        get() = !reduceTransparency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private var attemptedCompile: Boolean = false
    private var compiledShader: Any? = null
    private var lastUniforms: RavenGlassRefractionUniforms? = null
    private var cachedRefractionEffect: RenderEffect? = null
    private var cachedBlurRadiusPx: Float = -1f
    private var cachedPlatformBlur: Any? = null
    private var cachedComposeBlur: RenderEffect? = null

    private fun ensureShaderCompiled(): Any? {
        if (reduceTransparency || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (!attemptedCompile) {
            attemptedCompile = true
            compiledShader = runCatching {
                Api33OpticalBridge.compile(RAVEN_GLASS_REFRACTION_SHADER_SRC)
            }.getOrNull()
        }
        return compiledShader
    }

    actual fun resolveRenderEffect(uniforms: RavenGlassRefractionUniforms): RenderEffect? {
        if (reduceTransparency) return null
        val quantized = quantizeGlassRefractionUniforms(uniforms)
        val shader = ensureShaderCompiled()
        if (shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (quantized != lastUniforms) {
                lastUniforms = quantized
                updateBlurCache(quantized.blurRadiusPx)
                cachedRefractionEffect = Api33OpticalBridge.buildEffect(
                    shaderRef = shader,
                    uniforms = quantized,
                    blurRef = cachedPlatformBlur,
                )
            }
            return cachedRefractionEffect
        }
        return resolveBlurEffect(quantized.blurRadiusPx)
    }

    actual fun resolveBlurEffect(blurRadiusPx: Float): RenderEffect? {
        if (!supportsNativeBlur || !blurRadiusPx.isFinite()) return null
        val quantized = blurRadiusPx.coerceIn(0f, 80f).roundToInt().toFloat()
        updateBlurCache(quantized)
        return cachedComposeBlur
    }

    private fun updateBlurCache(radiusPx: Float) {
        if (radiusPx == cachedBlurRadiusPx) return
        cachedBlurRadiusPx = radiusPx
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && radiusPx > 0.5f) {
            val blur = Api31BlurBridge.createBlur(radiusPx)
            cachedPlatformBlur = blur
            cachedComposeBlur = Api31BlurBridge.toCompose(blur)
        } else {
            cachedPlatformBlur = null
            cachedComposeBlur = null
        }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private object Api31BlurBridge {
    fun createBlur(radiusPx: Float): Any =
        AndroidRenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)

    fun toCompose(effectRef: Any): RenderEffect =
        (effectRef as AndroidRenderEffect).asComposeRenderEffect()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object Api33OpticalBridge {
    fun compile(agslSource: String): Any = RuntimeShader(agslSource)

    fun buildEffect(
        shaderRef: Any,
        uniforms: RavenGlassRefractionUniforms,
        blurRef: Any?,
    ): RenderEffect {
        val shader = shaderRef as RuntimeShader
        shader.setFloatUniform("uSize", uniforms.width, uniforms.height)
        shader.setFloatUniform("uCornerRadius", uniforms.cornerRadiusPx)
        shader.setFloatUniform("uRefractionStrength", uniforms.refractionStrength)
        shader.setFloatUniform("uTouchPos", uniforms.touchX, uniforms.touchY)
        shader.setFloatUniform("uTouchStrength", uniforms.touchStrength)
        shader.setFloatUniform(
            "uHighlightColor",
            uniforms.highlightColor.red,
            uniforms.highlightColor.green,
            uniforms.highlightColor.blue,
            uniforms.highlightColor.alpha,
        )
        shader.setFloatUniform("uFresnelAlpha", uniforms.fresnelAlpha)
        val refraction = AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
        val blur = blurRef as? AndroidRenderEffect
        val finalEffect = if (blur != null) {
            AndroidRenderEffect.createChainEffect(refraction, blur)
        } else {
            refraction
        }
        return finalEffect.asComposeRenderEffect()
    }
}
