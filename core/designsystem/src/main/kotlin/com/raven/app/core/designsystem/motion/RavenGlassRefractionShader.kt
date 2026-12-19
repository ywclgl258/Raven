package com.raven.app.core.designsystem.motion

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenColors
import kotlin.math.roundToInt

/** Peak displacement strength of the live Liquid Glass edge lens. */
const val RAVEN_GLASS_REFRACTION_MAX_STRENGTH: Float = 0.9f

/** Default displacement strength of the live Liquid Glass edge lens. */
const val RAVEN_GLASS_REFRACTION_DEFAULT_STRENGTH: Float = 0.65f

/** Hard ceiling for the pointer-contact specular highlight alpha. */
const val RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA: Float = 0.32f

/** Hard ceiling for the Fresnel rim glow alpha at the glass border. */
const val RAVEN_GLASS_FRESNEL_MAX_ALPHA: Float = 0.35f

/** GPU-friendly blur radius cap for live scrolling backdrop passes (120Hz budget). */
val RAVEN_LIVE_BACKDROP_MAX_BLUR: Dp = 20.dp

/** Maximum dynamic blur radius allowed for transient state-swap bridges (`<= 2dp`). */
val RAVEN_TRANSIENT_BRIDGE_MAX_BLUR: Dp = 2.dp

internal const val RAVEN_GLASS_FRESNEL_DEFAULT_ALPHA: Float = 0.30f

private const val TOUCH_STRENGTH_EPSILON: Float = 0.002f
private const val TOUCH_STRENGTH_QUANTIZE: Float = 200f

/**
 * AGSL program for the live Liquid Glass surface pass:
 * - samples the glass backdrop layer (`content`) and bends it along the rounded-rect SDF normal
 *   near the rim with subtle chromatic edge dispersion (prismatic liquid lens);
 * - adds a directional 360-degree Fresnel rim (stronger top/bottom reflections, softer sides) plus
 *   a soft upper caustic sheen;
 * - adds a pointer-contact radial specular highlight at `uTouchPos`.
 */
internal const val RAVEN_GLASS_REFRACTION_AGSL: String = """
uniform shader content;
uniform float2 uSize;
uniform float uCornerRadius;
uniform float uRefractionStrength;
uniform float2 uTouchPos;
uniform float uTouchStrength;
uniform float4 uHighlightColor;
uniform float uFresnelAlpha;

float ravenGlassSdf(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + radius;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - radius;
}

half4 main(float2 fragCoord) {
    float2 size = max(uSize, float2(1.0));
    float2 center = size * 0.5;
    float2 p = fragCoord - center;
    float radius = clamp(uCornerRadius, 0.0, min(size.x, size.y) * 0.5);
    float dist = ravenGlassSdf(p, center, radius);
    float bandWidth = max(min(radius, min(size.x, size.y) * 0.42), 1.0);
    float edgeBand = clamp(-dist / bandWidth, 0.0, 1.0);

    float2 grad = float2(
        ravenGlassSdf(p + float2(1.0, 0.0), center, radius) - ravenGlassSdf(p - float2(1.0, 0.0), center, radius),
        ravenGlassSdf(p + float2(0.0, 1.0), center, radius) - ravenGlassSdf(p - float2(0.0, 1.0), center, radius)
    );
    float2 normal = grad / max(length(grad), 1e-5);

    float lens = pow(1.0 - edgeBand, 1.65) * clamp(uRefractionStrength, 0.0, 0.9);
    float2 displace = normal * lens * bandWidth * 0.24;
    float2 maxCoord = max(size - float2(1.0), float2(0.0));
    float2 samplePos = clamp(fragCoord - displace, float2(0.0), maxCoord);
    float2 samplePosR = clamp(fragCoord - displace * 1.12, float2(0.0), maxCoord);
    float2 samplePosB = clamp(fragCoord - displace * 0.88, float2(0.0), maxCoord);

    half4 base = content.eval(samplePos);
    half rChan = content.eval(samplePosR).r;
    half bChan = content.eval(samplePosB).b;
    float3 refracted = float3(mix(float(base.r), float(rChan), 0.60), float(base.g), mix(float(base.b), float(bChan), 0.60));
    float luma = dot(refracted, float3(0.2126, 0.7152, 0.0722));
    refracted = clamp(mix(float3(luma), refracted, 1.50) + float3(0.012 * float(base.a)), float3(0.0), float3(1.0));

    float rimBand = clamp(min(bandWidth, 22.0), 1.0, bandWidth);
    float rimEdge = clamp(-dist / rimBand, 0.0, 1.0);
    float diagLight = clamp(dot(normalize(float2(-0.55, -0.83)), normal) * 0.5 + 0.5, 0.0, 1.0);
    float rim = pow(1.0 - rimEdge, 3.2) * clamp(uFresnelAlpha, 0.0, 0.35) * mix(0.35, 1.15, diagLight);

    float yFrac = clamp(fragCoord.y / size.y, 0.0, 1.0);
    float topCaustic = pow(max(0.0, 1.0 - yFrac * 4.5), 2.6) * clamp(uFresnelAlpha, 0.0, 0.35) * 0.06;

    float2 touchDelta = fragCoord - uTouchPos;
    float touchDist = length(touchDelta) / max(min(size.x, size.y) * 0.65, 1.0);
    float touch = exp(-touchDist * touchDist * 4.2) * clamp(uTouchStrength, 0.0, 0.32);

    float spec = clamp(rim + topCaustic + touch, 0.0, 0.58);
    float3 rgb = refracted + uHighlightColor.rgb * spec;
    float alpha = clamp(float(base.a) + spec * 0.85, 0.0, 1.0);
    return half4(clamp(rgb, float3(0.0), float3(alpha)), alpha);
}
"""

/** Sanitized uniform bundle for [RAVEN_GLASS_REFRACTION_AGSL]. */
@Immutable
data class RavenGlassRefractionUniforms(
    val width: Float,
    val height: Float,
    val cornerRadiusPx: Float,
    val refractionStrength: Float,
    val touchX: Float,
    val touchY: Float,
    val touchStrength: Float,
    val fresnelAlpha: Float,
    val highlightColor: Color,
    val blurRadiusPx: Float = 0f,
)

fun clampGlassRefractionStrength(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0f, RAVEN_GLASS_REFRACTION_MAX_STRENGTH) else 0f

fun clampGlassTouchHighlight(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0f, RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA) else 0f

fun clampGlassFresnelAlpha(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0f, RAVEN_GLASS_FRESNEL_MAX_ALPHA) else 0f

/** Clamps and sanitizes all parameters for the live Liquid Glass refraction pass. */
fun resolveGlassRefractionUniforms(
    width: Float,
    height: Float,
    cornerRadiusPx: Float = 0f,
    refractionStrength: Float = RAVEN_GLASS_REFRACTION_DEFAULT_STRENGTH,
    touch: Offset = Offset.Zero,
    touchStrength: Float = 0f,
    fresnelAlpha: Float = RAVEN_GLASS_FRESNEL_DEFAULT_ALPHA,
    highlightColor: Color = RavenColors.OpticalRim,
    blurRadiusPx: Float = 0f,
): RavenGlassRefractionUniforms {
    val safeWidth = if (width.isFinite()) width.coerceAtLeast(1f) else 1f
    val safeHeight = if (height.isFinite()) height.coerceAtLeast(1f) else 1f
    val maxRadius = minOf(safeWidth, safeHeight) * 0.5f
    val safeBlur = if (blurRadiusPx.isFinite()) blurRadiusPx.coerceIn(0f, 80f) else 0f
    return RavenGlassRefractionUniforms(
        width = safeWidth,
        height = safeHeight,
        cornerRadiusPx = if (cornerRadiusPx.isFinite()) cornerRadiusPx.coerceIn(0f, maxRadius) else 0f,
        refractionStrength = clampGlassRefractionStrength(refractionStrength),
        touchX = if (touch.x.isFinite()) touch.x.coerceIn(0f, safeWidth) else 0f,
        touchY = if (touch.y.isFinite()) touch.y.coerceIn(0f, safeHeight) else 0f,
        touchStrength = clampGlassTouchHighlight(touchStrength),
        fresnelAlpha = clampGlassFresnelAlpha(fresnelAlpha),
        highlightColor = highlightColor,
        blurRadiusPx = safeBlur,
    )
}

/** Quantizes dynamic draw-phase uniforms so idle frames and sub-pixel pointer jitter trigger zero effect rebuilds. */
internal fun quantizeGlassRefractionUniforms(uniforms: RavenGlassRefractionUniforms): RavenGlassRefractionUniforms {
    val activeTouch = uniforms.touchStrength >= TOUCH_STRENGTH_EPSILON
    return uniforms.copy(
        width = uniforms.width.roundToInt().toFloat().coerceAtLeast(1f),
        height = uniforms.height.roundToInt().toFloat().coerceAtLeast(1f),
        cornerRadiusPx = uniforms.cornerRadiusPx.roundToInt().toFloat(),
        touchX = if (activeTouch) uniforms.touchX.roundToInt().toFloat() else 0f,
        touchY = if (activeTouch) uniforms.touchY.roundToInt().toFloat() else 0f,
        touchStrength = if (activeTouch) {
            (uniforms.touchStrength * TOUCH_STRENGTH_QUANTIZE).roundToInt() / TOUCH_STRENGTH_QUANTIZE
        } else {
            0f
        },
        blurRadiusPx = uniforms.blurRadiusPx.roundToInt().toFloat(),
    )
}

/** Live AGSL refraction runs only on API 33+, outside reduced transparency and within the glass budget. */
fun shouldUseLiveGlassRefraction(
    sdkInt: Int = Build.VERSION.SDK_INT,
    reduceTransparency: Boolean = false,
    liveGlass: Boolean = true,
): Boolean = liveGlass && supportsAgslShaders(sdkInt = sdkInt, reduceTransparency = reduceTransparency)

/**
 * Stateful holder for a compiled API 33+ AGSL glass-refraction [RuntimeShader], its cached blur
 * effect, and its latest composed [ComposeRenderEffect]. Re-binds only when quantized uniforms
 * change, reusing both the compiled shader and the blur node across 120fps touch frames.
 */
class RavenGlassRefractionShader private constructor(
    private val runtimeShader: Any,
    internal var renderEffect: Any,
    internal var composeRenderEffect: ComposeRenderEffect?,
) {
    private var lastUniforms: RavenGlassRefractionUniforms? = null
    private var cachedBlurRadiusPx: Float = -1f
    private var cachedBlurEffect: Any? = null

    /** Pushes quantized [uniforms] into the GPU [RuntimeShader] and refreshes the cached effect only on change. */
    fun updateUniforms(uniforms: RavenGlassRefractionUniforms) {
        if (Build.VERSION.SDK_INT < RAVEN_AGSL_MIN_SDK) return
        val quantized = quantizeGlassRefractionUniforms(uniforms)
        if (quantized == lastUniforms) return
        lastUniforms = quantized
        if (quantized.blurRadiusPx != cachedBlurRadiusPx) {
            cachedBlurRadiusPx = quantized.blurRadiusPx
            cachedBlurEffect = Api33GlassRefractionBridge.createBlurOrNull(quantized.blurRadiusPx)
        }
        val built = Api33GlassRefractionBridge.updateAndBuildEffect(runtimeShader, quantized, cachedBlurEffect)
        renderEffect = built.first
        composeRenderEffect = built.second
    }

    internal companion object {
        fun createOrNull(
            sdkInt: Int = Build.VERSION.SDK_INT,
            reduceTransparency: Boolean = false,
        ): RavenGlassRefractionShader? {
            if (!supportsAgslShaders(sdkInt = sdkInt, reduceTransparency = reduceTransparency)) return null
            if (Build.VERSION.SDK_INT < RAVEN_AGSL_MIN_SDK) return null
            return runCatching {
                val triple = Api33GlassRefractionBridge.compile(RAVEN_GLASS_REFRACTION_AGSL)
                RavenGlassRefractionShader(triple.first, triple.second, triple.third)
            }.getOrNull()
        }
    }
}

/** Creates a reusable [RavenGlassRefractionShader] on API 33+ when [reduceTransparency] is `false`. */
fun createRavenGlassRefractionShader(
    sdkInt: Int = Build.VERSION.SDK_INT,
    reduceTransparency: Boolean = false,
): RavenGlassRefractionShader? = RavenGlassRefractionShader.createOrNull(
    sdkInt = sdkInt,
    reduceTransparency = reduceTransparency,
)

/** Applies the cached composed runtime-shader [RenderEffect] to a graphics layer (API 33+ only). */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
fun applyRavenGlassRefractionEffect(layer: GraphicsLayerScope, shader: RavenGlassRefractionShader) {
    layer.renderEffect = shader.composeRenderEffect ?: (shader.renderEffect as? RenderEffect)?.asComposeRenderEffect()
}

/** Cached native backdrop blur effect for API 31–32 so scrolling frames avoid reallocating Blur nodes. */
internal class RavenBackdropBlurCache {
    private var cachedRadiusPx: Float = -1f
    private var cachedEffect: ComposeRenderEffect? = null

    @RequiresApi(Build.VERSION_CODES.S)
    fun resolve(blurRadiusPx: Float): ComposeRenderEffect? {
        val quantized = if (blurRadiusPx.isFinite()) blurRadiusPx.roundToInt().toFloat() else 0f
        if (quantized != cachedRadiusPx) {
            cachedRadiusPx = quantized
            cachedEffect = if (quantized > 0.5f) {
                RenderEffect.createBlurEffect(quantized, quantized, Shader.TileMode.CLAMP).asComposeRenderEffect()
            } else {
                null
            }
        }
        return cachedEffect
    }
}

/**
 * Transient `<= 2dp` Gaussian blur bridge for cross-fading text/icon state swaps (API 31+ only;
 * no-op under reduced motion or when [blurDp] <= 0).
 */
fun Modifier.ravenTransientBlur(blurDp: Dp, motionReduced: Boolean): Modifier {
    if (motionReduced || blurDp <= 0.dp || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
    val clamped = blurDp.coerceAtMost(RAVEN_TRANSIENT_BRIDGE_MAX_BLUR)
    return graphicsLayer {
        val radiusPx = clamped.toPx()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && radiusPx > 0.25f) {
            renderEffect = RenderEffect
                .createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                .asComposeRenderEffect()
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object Api33GlassRefractionBridge {
    fun compile(agslSource: String): Triple<Any, Any, ComposeRenderEffect> {
        val shader = RuntimeShader(agslSource)
        val effect = RenderEffect.createRuntimeShaderEffect(shader, "content")
        return Triple(shader, effect, effect.asComposeRenderEffect())
    }

    fun createBlurOrNull(blurRadiusPx: Float): Any? = if (blurRadiusPx > 0.5f) {
        RenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
    } else {
        null
    }

    fun updateAndBuildEffect(
        shaderRef: Any,
        uniforms: RavenGlassRefractionUniforms,
        cachedBlurRef: Any?,
    ): Pair<Any, ComposeRenderEffect> {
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
        val refraction = RenderEffect.createRuntimeShaderEffect(shader, "content")
        val blur = cachedBlurRef as? RenderEffect
        val finalEffect = if (blur != null) RenderEffect.createChainEffect(refraction, blur) else refraction
        return finalEffect to finalEffect.asComposeRenderEffect()
    }
}
