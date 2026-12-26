package com.raven.app.shared.designsystem.theme

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import kotlin.math.roundToInt

/**
 * Windows Desktop optical renderer powered by Skiko:
 * compiles [RAVEN_GLASS_REFRACTION_SHADER_SRC] as SkSL via [RuntimeEffect.makeForShader]
 * and chains it with [ImageFilter.makeBlur]. Gracefully returns `null` when
 * [reduceTransparency] is enabled or shader compilation fails.
 */
actual class PlatformOpticalRenderer actual constructor(
    private val reduceTransparency: Boolean,
) {
    private val runtimeEffect: RuntimeEffect? = if (reduceTransparency) {
        null
    } else {
        runCatching { RuntimeEffect.makeForShader(RAVEN_GLASS_REFRACTION_SHADER_SRC) }.getOrNull()
    }

    actual val supportsRuntimeShader: Boolean
        get() = !reduceTransparency && runtimeEffect != null

    actual val supportsNativeBlur: Boolean
        get() = !reduceTransparency

    private var lastUniforms: RavenGlassRefractionUniforms? = null
    private var cachedRefractionEffect: RenderEffect? = null
    private var cachedBlurRadiusPx: Float = -1f
    private var cachedSkiaBlur: ImageFilter? = null
    private var cachedComposeBlur: RenderEffect? = null

    actual fun resolveRenderEffect(uniforms: RavenGlassRefractionUniforms): RenderEffect? {
        if (reduceTransparency) return null
        val quantized = quantizeGlassRefractionUniforms(uniforms)
        val effect = runtimeEffect ?: return resolveBlurEffect(quantized.blurRadiusPx)
        if (quantized != lastUniforms) {
            lastUniforms = quantized
            updateBlurCache(quantized.blurRadiusPx)
            cachedRefractionEffect = runCatching {
                val builder = RuntimeShaderBuilder(effect).apply {
                    uniform("uSize", quantized.width, quantized.height)
                    uniform("uCornerRadius", quantized.cornerRadiusPx)
                    uniform("uRefractionStrength", quantized.refractionStrength)
                    uniform("uTouchPos", quantized.touchX, quantized.touchY)
                    uniform("uTouchStrength", quantized.touchStrength)
                    uniform(
                        "uHighlightColor",
                        quantized.highlightColor.red,
                        quantized.highlightColor.green,
                        quantized.highlightColor.blue,
                        quantized.highlightColor.alpha,
                    )
                    uniform("uFresnelAlpha", quantized.fresnelAlpha)
                }
                val filter = ImageFilter.makeRuntimeShader(
                    runtimeShaderBuilder = builder,
                    shaderName = "content",
                    input = cachedSkiaBlur,
                )
                filter.asComposeRenderEffect()
            }.getOrNull()
        }
        return cachedRefractionEffect ?: resolveBlurEffect(quantized.blurRadiusPx)
    }

    actual fun resolveBlurEffect(blurRadiusPx: Float): RenderEffect? {
        if (reduceTransparency || !blurRadiusPx.isFinite()) return null
        val quantized = blurRadiusPx.coerceIn(0f, 80f).roundToInt().toFloat()
        updateBlurCache(quantized)
        return cachedComposeBlur
    }

    private fun updateBlurCache(radiusPx: Float) {
        if (radiusPx == cachedBlurRadiusPx) return
        cachedBlurRadiusPx = radiusPx
        if (radiusPx > 0.5f) {
            val blur = ImageFilter.makeBlur(radiusPx, radiusPx, FilterTileMode.CLAMP)
            cachedSkiaBlur = blur
            cachedComposeBlur = blur.asComposeRenderEffect()
        } else {
            cachedSkiaBlur = null
            cachedComposeBlur = null
        }
    }
}
