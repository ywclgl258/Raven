package com.raven.app.shared.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** HarmonyOS v5.0 Immersive Light / Liquid Glass semantic variant. */
enum class RavenGlassVariant {
    Regular,
    Clear,
}

/** Minimum readable ink level guaranteed over a [RavenMaterialTier] surface. */
enum class RavenInkLevel {
    Primary,
    Secondary,
    Tertiary,
}

/** Maps [RavenGlassVariant] to its default [RavenMaterialTier]. */
fun RavenGlassVariant.defaultMaterialTier(): RavenMaterialTier = when (this) {
    RavenGlassVariant.Regular -> RavenMaterialTier.REGULAR
    RavenGlassVariant.Clear -> RavenMaterialTier.THIN
}

/** Allowed optical tiers per variant (text-dense Regular vs media-HUD Clear). */
fun RavenGlassVariant.allowedTiers(): Set<RavenMaterialTier> = when (this) {
    RavenGlassVariant.Regular -> setOf(
        RavenMaterialTier.REGULAR,
        RavenMaterialTier.THICK,
        RavenMaterialTier.ULTRA_THICK,
    )
    RavenGlassVariant.Clear -> setOf(
        RavenMaterialTier.ULTRA_THIN,
        RavenMaterialTier.THIN,
    )
}

/** Optical gradient stops, rim alphas, blur radius, saturation, and fallback alpha for a tier. */
@Immutable
data class RavenMaterialSpec(
    val topAlpha: Float,
    val bottomAlpha: Float,
    val rimTopAlpha: Float,
    val rimBottomAlpha: Float,
    val blurRadius: Dp,
    val saturation: Float,
    val tintAlpha: Float,
    val noBlurTintAlpha: Float,
    val noBlurRimTopAlpha: Float,
    val minTextLevel: RavenInkLevel,
)

private val MaterialSpecs: Map<RavenMaterialTier, RavenMaterialSpec> = mapOf(
    RavenMaterialTier.ULTRA_THIN to RavenMaterialSpec(
        topAlpha = 0.24f, bottomAlpha = 0.34f, rimTopAlpha = 0.22f, rimBottomAlpha = 0.08f,
        blurRadius = 8.dp, saturation = 1.25f, tintAlpha = 0.28f, noBlurTintAlpha = 0.72f,
        noBlurRimTopAlpha = 0.28f, minTextLevel = RavenInkLevel.Primary,
    ),
    RavenMaterialTier.THIN to RavenMaterialSpec(
        topAlpha = 0.36f, bottomAlpha = 0.48f, rimTopAlpha = 0.24f, rimBottomAlpha = 0.09f,
        blurRadius = 12.dp, saturation = 1.32f, tintAlpha = 0.40f, noBlurTintAlpha = 0.78f,
        noBlurRimTopAlpha = 0.30f, minTextLevel = RavenInkLevel.Primary,
    ),
    RavenMaterialTier.REGULAR to RavenMaterialSpec(
        topAlpha = 0.56f, bottomAlpha = 0.68f, rimTopAlpha = 0.26f, rimBottomAlpha = 0.10f,
        blurRadius = 16.dp, saturation = 1.40f, tintAlpha = 0.62f, noBlurTintAlpha = 0.86f,
        noBlurRimTopAlpha = 0.32f, minTextLevel = RavenInkLevel.Secondary,
    ),
    RavenMaterialTier.THICK to RavenMaterialSpec(
        topAlpha = 0.72f, bottomAlpha = 0.84f, rimTopAlpha = 0.28f, rimBottomAlpha = 0.11f,
        blurRadius = 20.dp, saturation = 1.45f, tintAlpha = 0.78f, noBlurTintAlpha = 0.92f,
        noBlurRimTopAlpha = 0.34f, minTextLevel = RavenInkLevel.Tertiary,
    ),
    RavenMaterialTier.ULTRA_THICK to RavenMaterialSpec(
        topAlpha = 0.86f, bottomAlpha = 0.94f, rimTopAlpha = 0.30f, rimBottomAlpha = 0.12f,
        blurRadius = 24.dp, saturation = 1.50f, tintAlpha = 0.90f, noBlurTintAlpha = 0.96f,
        noBlurRimTopAlpha = 0.36f, minTextLevel = RavenInkLevel.Tertiary,
    ),
)

/** Resolves [tier] clamped into the allowed tier set of [variant]. */
fun resolveMaterialSpec(
    tier: RavenMaterialTier,
    variant: RavenGlassVariant = RavenGlassVariant.Regular,
): RavenMaterialSpec {
    val allowed = variant.allowedTiers()
    val coerced = if (tier in allowed) {
        tier
    } else {
        when (variant) {
            RavenGlassVariant.Regular -> RavenMaterialTier.REGULAR
            RavenGlassVariant.Clear -> if (tier == RavenMaterialTier.REGULAR) {
                RavenMaterialTier.THIN
            } else {
                RavenMaterialTier.ULTRA_THIN
            }
        }
    }
    return MaterialSpecs.getValue(coerced)
}

/** Peak displacement strength of the live optical glass edge lens. */
const val RAVEN_GLASS_REFRACTION_MAX_STRENGTH: Float = 0.9f

/** Default displacement strength of the live optical glass edge lens. */
const val RAVEN_GLASS_REFRACTION_DEFAULT_STRENGTH: Float = 0.82f

/** Hard ceiling for the pointer-contact specular highlight alpha. */
const val RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA: Float = 0.32f

/** Hard ceiling for the Fresnel rim glow alpha at the glass border. */
const val RAVEN_GLASS_FRESNEL_MAX_ALPHA: Float = 0.35f

/** GPU-friendly blur radius cap for live scrolling backdrop passes. */
val RAVEN_LIVE_BACKDROP_MAX_BLUR: Dp = 24.dp

/** Dimming overlay applied only to `Clear` glass placed over bright media backdrops. */
const val RAVEN_BRIGHT_BACKDROP_DIM_ALPHA: Float = 0.35f

internal const val RAVEN_GLASS_FRESNEL_DEFAULT_ALPHA: Float = 0.30f
private const val TOUCH_STRENGTH_EPSILON: Float = 0.002f
private const val TOUCH_STRENGTH_QUANTIZE: Float = 200f

/**
 * Shared AGSL (Android API 33+) / SkSL (Windows Skiko) program for the optical glass edge lens:
 * analytical rounded-rect SDF meniscus, corner chromatic dispersion, vibrancy boost,
 * 45-degree dual-opposite rim glow, and radial pointer-contact specular light.
 */
internal const val RAVEN_GLASS_REFRACTION_SHADER_SRC: String = """
uniform shader content;
uniform float2 uSize;
uniform float uCornerRadius;
uniform float uRefractionStrength;
uniform float2 uTouchPos;
uniform float uTouchStrength;
uniform float4 uHighlightColor;
uniform float uFresnelAlpha;

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        float2 m = max(cornerCoord, 0.0);
        return sign(coord) * (m / max(length(m), 1e-5));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}

float circleMap(float x) {
    float cx = clamp(x, 0.0, 1.0);
    return 1.0 - sqrt(max(1.0 - cx * cx, 0.0));
}

half4 main(float2 fragCoord) {
    float2 size = max(uSize, float2(1.0));
    float2 halfSize = size * 0.5;
    float2 p = fragCoord - halfSize;
    float minHalf = min(halfSize.x, halfSize.y);
    float radius = clamp(uCornerRadius, 0.0, minHalf);
    float sd = sdRoundedRect(p, halfSize, radius);
    float sdClamped = min(sd, 0.0);

    float refractionHeight = clamp(min(max(radius * 0.78, minHalf * 0.58), minHalf * 0.88), 2.0, 96.0);
    float strength = clamp(uRefractionStrength, 0.0, 0.9) / 0.82;
    float refractionAmount = -refractionHeight * 0.96 * strength;
    float gradRadius = min(radius * 1.5, minHalf);
    float2 baseGrad = gradSdRoundedRect(p, halfSize, gradRadius);
    float2 radialDir = p / max(length(p), 1e-4);
    float2 lensVec = baseGrad + 0.26 * radialDir;
    float2 grad = lensVec / max(length(lensVec), 1e-5);
    float2 maxCoord = max(size - float2(1.0), float2(0.0));

    half4 sampled = half4(0.0);
    if (-sdClamped >= refractionHeight) {
        sampled = content.eval(clamp(fragCoord, float2(0.0), maxCoord));
    } else {
        float d = circleMap(1.0 - (-sdClamped / refractionHeight)) * refractionAmount;
        float2 refractedCoord = fragCoord + d * grad;
        float cornerFactor = (p.x * p.y) / max(halfSize.x * halfSize.y, 1.0);
        if (abs(cornerFactor) < 0.08) {
            sampled = content.eval(clamp(refractedCoord, float2(0.0), maxCoord));
        } else {
            float2 disp = d * grad * (0.44 * cornerFactor);
            half4 red = content.eval(clamp(refractedCoord + disp, float2(0.0), maxCoord));
            sampled.r += red.r / 3.5; sampled.a += red.a / 7.0;
            half4 orange = content.eval(clamp(refractedCoord + disp * 0.6667, float2(0.0), maxCoord));
            sampled.r += orange.r / 3.5; sampled.g += orange.g / 7.0; sampled.a += orange.a / 7.0;
            half4 yellow = content.eval(clamp(refractedCoord + disp * 0.3333, float2(0.0), maxCoord));
            sampled.r += yellow.r / 3.5; sampled.g += yellow.g / 3.5; sampled.a += yellow.a / 7.0;
            half4 green = content.eval(clamp(refractedCoord, float2(0.0), maxCoord));
            sampled.g += green.g / 3.5; sampled.a += green.a / 7.0;
            half4 cyan = content.eval(clamp(refractedCoord - disp * 0.3333, float2(0.0), maxCoord));
            sampled.g += cyan.g / 3.5; sampled.b += cyan.b / 3.0; sampled.a += cyan.a / 7.0;
            half4 blue = content.eval(clamp(refractedCoord - disp * 0.6667, float2(0.0), maxCoord));
            sampled.b += blue.b / 3.0; sampled.a += blue.a / 7.0;
            half4 purple = content.eval(clamp(refractedCoord - disp, float2(0.0), maxCoord));
            sampled.r += purple.r / 7.0; sampled.b += purple.b / 3.0; sampled.a += purple.a / 7.0;
        }
    }

    float3 refracted = float3(sampled.rgb);
    float baseAlpha = float(sampled.a);
    float luma = dot(refracted, float3(0.2126, 0.7152, 0.0722));
    refracted = clamp(mix(float3(luma), refracted, 1.54) + float3(0.014, 0.019, 0.030) * baseAlpha, float3(0.0), float3(1.0));
    float outLuma = dot(refracted, float3(0.2126, 0.7152, 0.0722));
    if (outLuma > 0.50) {
        refracted *= (0.50 + (outLuma - 0.50) * 0.34) / outLuma;
    }

    float d45 = dot(baseGrad, float2(0.70710678, 0.70710678));
    float angleGlow = pow(abs(d45), 1.35);
    float rimDepth = clamp(-sdClamped / 8.0, 0.0, 1.0);
    float rim = pow(1.0 - rimDepth, 2.25) * clamp(uFresnelAlpha, 0.0, 0.35) * (0.20 + 1.28 * angleGlow);

    float yFrac = clamp(fragCoord.y / size.y, 0.0, 1.0);
    float topCaustic = pow(max(0.0, 1.0 - yFrac * 3.2), 2.1) * clamp(uFresnelAlpha, 0.0, 0.35) * 0.08;

    float touchRadius = max(min(size.x, size.y) * 1.15, 1.0);
    float touchDist = length(fragCoord - uTouchPos);
    float touch = pow(1.0 - clamp(touchDist / touchRadius, 0.0, 1.0), 1.8) * clamp(uTouchStrength, 0.0, 0.32);

    float spec = clamp(rim + topCaustic + touch, 0.0, 0.64);
    float3 rgb = refracted + uHighlightColor.rgb * spec;
    float alpha = clamp(baseAlpha + spec * 0.88, 0.0, 1.0);
    return half4(clamp(rgb, float3(0.0), float3(alpha)), alpha);
}
"""

/** Sanitized uniform bundle shared by Android AGSL and Windows Skiko SkSL renderers. */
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

/** Clamps and sanitizes all parameters for the optical glass refraction shader pass. */
fun resolveGlassRefractionUniforms(
    width: Float,
    height: Float,
    cornerRadiusPx: Float = 0f,
    refractionStrength: Float = RAVEN_GLASS_REFRACTION_DEFAULT_STRENGTH,
    touch: Offset = Offset.Zero,
    touchStrength: Float = 0f,
    fresnelAlpha: Float = RAVEN_GLASS_FRESNEL_DEFAULT_ALPHA,
    highlightColor: Color = RavenColors.LightRimTop,
    blurRadiusPx: Float = 0f,
): RavenGlassRefractionUniforms {
    val safeWidth = if (width.isFinite()) width.coerceAtLeast(1f) else 1f
    val safeHeight = if (height.isFinite()) height.coerceAtLeast(1f) else 1f
    val maxRadius = minOf(safeWidth, safeHeight) * 0.5f
    return RavenGlassRefractionUniforms(
        width = safeWidth,
        height = safeHeight,
        cornerRadiusPx = if (cornerRadiusPx.isFinite()) cornerRadiusPx.coerceIn(0f, maxRadius) else 0f,
        refractionStrength = if (refractionStrength.isFinite()) {
            refractionStrength.coerceIn(0f, RAVEN_GLASS_REFRACTION_MAX_STRENGTH)
        } else {
            0f
        },
        touchX = if (touch.x.isFinite()) touch.x.coerceIn(0f, safeWidth) else 0f,
        touchY = if (touch.y.isFinite()) touch.y.coerceIn(0f, safeHeight) else 0f,
        touchStrength = if (touchStrength.isFinite()) {
            touchStrength.coerceIn(0f, RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA)
        } else {
            0f
        },
        fresnelAlpha = if (fresnelAlpha.isFinite()) {
            fresnelAlpha.coerceIn(0f, RAVEN_GLASS_FRESNEL_MAX_ALPHA)
        } else {
            0f
        },
        highlightColor = highlightColor,
        blurRadiusPx = if (blurRadiusPx.isFinite()) blurRadiusPx.coerceIn(0f, 80f) else 0f,
    )
}

/** Quantizes dynamic uniforms so idle frames and sub-pixel jitter avoid effect rebuilds. */
fun quantizeGlassRefractionUniforms(uniforms: RavenGlassRefractionUniforms): RavenGlassRefractionUniforms {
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

/** Platform optical blur & refraction renderer (Android API 33+ AGSL ↔ Windows Skiko SkSL). */
expect class PlatformOpticalRenderer(reduceTransparency: Boolean) {
    val supportsRuntimeShader: Boolean
    val supportsNativeBlur: Boolean
    fun resolveRenderEffect(uniforms: RavenGlassRefractionUniforms): RenderEffect?
    fun resolveBlurEffect(blurRadiusPx: Float): RenderEffect?
}
