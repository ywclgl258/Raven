package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Optical material levels, from the most translucent to the most opaque. */
enum class RavenMaterialTier {
    ULTRA_THIN,
    THIN,
    REGULAR,
    THICK,
    ULTRA_THICK,
}

/** Minimum readable ink level guaranteed over a [RavenMaterialTier] frosted surface. */
enum class RavenInkLevel { Primary, Secondary, Tertiary }

/** Optical gradient stops, rim alphas, blur sigma, saturation and no-blur compensation for a [RavenMaterialTier]. */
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

/** Applies optical frost under content while keeping the foreground crisp. */
@Composable
fun Modifier.ravenFrostedSurface(
    reduceTransparency: Boolean = LocalReduceTransparency.current,
    shape: Shape = RavenShapes.CardShape,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 1.dp,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
): Modifier {
    val colors = LocalRavenColors.current
    val frosted = RavenMotion.supportsOpticalFrost(reduceTransparency)
    val noBlurLook = !RavenMotion.supportsNativeBlur(reduceTransparency = reduceTransparency)
    val darkTheme = LocalRavenDarkTheme.current
    val spec = RavenMotion.materialSpec(tier)
    return clip(shape)
        .opticalBackground(colors, shape, spec, frosted, darkTheme, noBlurLook)
        .opticalBorder(colors, shape, spec, frosted, darkTheme, borderColor, borderWidth, noBlurLook)
}

/**
 * Draws the standalone background of a frosted surface.
 *
 * [blurRadius] is retained for source compatibility and represents the nominal optical tier blur
 * budget; pure multi-stop Compose gradients are used across API 24+ to avoid per-frame compositor
 * blur jank (window-level RenderEffect blur is handled separately by `RavenWindowBlurEffect`).
 */
@Composable
fun Modifier.ravenFrostedBackdropLayer(
    reduceTransparency: Boolean = LocalReduceTransparency.current,
    shape: Shape = RavenShapes.CardShape,
    @Suppress("UNUSED_PARAMETER") blurRadius: Dp = RavenMotion.DefaultFrostBlurRadius,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
): Modifier = clip(shape).opticalBackground(
    colors = LocalRavenColors.current,
    shape = shape,
    spec = RavenMotion.materialSpec(tier),
    frosted = RavenMotion.supportsOpticalFrost(reduceTransparency),
    darkTheme = LocalRavenDarkTheme.current,
    noBlurLook = !RavenMotion.supportsNativeBlur(reduceTransparency = reduceTransparency),
)

/**
 * Draws a separate frosted backdrop layer beneath [content].
 * [blurRadius] is forwarded to [ravenFrostedBackdropLayer] for API compatibility.
 */
@Composable
fun RavenFrostedBox(
    modifier: Modifier = Modifier,
    shape: Shape = RavenShapes.CardShape,
    reduceTransparency: Boolean = LocalReduceTransparency.current,
    blurRadius: Dp = RavenMotion.DefaultFrostBlurRadius,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 1.5.dp,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val frosted = RavenMotion.supportsOpticalFrost(reduceTransparency)
    val noBlurLook = !RavenMotion.supportsNativeBlur(reduceTransparency = reduceTransparency)
    val darkTheme = LocalRavenDarkTheme.current
    val spec = RavenMotion.materialSpec(tier)
    Box(
        modifier = modifier.clip(shape)
            .opticalBorder(colors, shape, spec, frosted, darkTheme, borderColor, borderWidth, noBlurLook),
        contentAlignment = contentAlignment,
    ) {
        Box(
            modifier = Modifier.matchParentSize().ravenFrostedBackdropLayer(
                reduceTransparency = reduceTransparency,
                shape = shape,
                blurRadius = blurRadius,
                tier = tier,
            ),
        )
        content()
    }
}

internal fun resolveOpticalBackdropAlphas(
    spec: RavenMaterialSpec,
    darkTheme: Boolean,
    noBlurLook: Boolean = false,
): Pair<Float, Float> {
    val rawTop = if (noBlurLook) spec.noBlurTintAlpha else spec.topAlpha
    val rawBottom = if (noBlurLook) (spec.noBlurTintAlpha + 0.06f).coerceAtMost(1f) else spec.bottomAlpha
    val topAlpha = if (darkTheme) rawTop else rawTop.coerceAtLeast(0.92f)
    val bottomAlpha = if (darkTheme) rawBottom else rawBottom.coerceAtLeast(0.92f)
    return topAlpha to bottomAlpha
}

private fun Modifier.opticalBackground(
    colors: RavenExtendedColors,
    shape: Shape,
    spec: RavenMaterialSpec,
    frosted: Boolean,
    darkTheme: Boolean,
    noBlurLook: Boolean = false,
): Modifier {
    if (!frosted) return background(colors.frostedFallbackScrim, shape)

    val (topAlpha, bottomAlpha) = resolveOpticalBackdropAlphas(spec, darkTheme, noBlurLook)
    return background(
        brush = Brush.verticalGradient(
            colors = listOf(colors.surface2.copy(alpha = topAlpha), colors.surface1.copy(alpha = bottomAlpha)),
        ),
        shape = shape,
    )
}

@Immutable
internal data class RavenOpticalBorderStops(
    val top: Color,
    val bottom: Color,
)

/**
 * Resolves the optical border colors for frosted and opaque surfaces:
 * - Default neutral [borderColor] (`colors.hairline`) uses the vertical specular rim gradient.
 * - Any explicit semantic [borderColor] (such as `colors.crimson`) is preserved with a subtle
 *   top highlight lift when frosted, rather than silently falling back to neutral white.
 */
internal fun resolveOpticalBorderStops(
    colors: RavenExtendedColors,
    spec: RavenMaterialSpec,
    frosted: Boolean,
    darkTheme: Boolean,
    borderColor: Color,
    noBlurLook: Boolean = false,
): RavenOpticalBorderStops? {
    if (borderColor == Color.Transparent) return null
    if (!frosted) return RavenOpticalBorderStops(top = borderColor, bottom = borderColor)

    if (borderColor == colors.hairline) {
        val rimColor = if (darkTheme) RavenColors.OpticalRim else colors.inkPrimary
        val rimTop = if (noBlurLook) spec.noBlurRimTopAlpha else spec.rimTopAlpha
        return RavenOpticalBorderStops(
            top = rimColor.copy(alpha = rimTop),
            bottom = rimColor.copy(alpha = spec.rimBottomAlpha),
        )
    }
    val topAlpha = (borderColor.alpha + 0.14f).coerceAtMost(1f)
    return RavenOpticalBorderStops(
        top = borderColor.copy(alpha = topAlpha),
        bottom = borderColor,
    )
}

private fun Modifier.opticalBorder(
    colors: RavenExtendedColors,
    shape: Shape,
    spec: RavenMaterialSpec,
    frosted: Boolean,
    darkTheme: Boolean,
    borderColor: Color,
    borderWidth: Dp,
    noBlurLook: Boolean = false,
): Modifier {
    if (borderWidth <= 0.dp) return this
    val stops = resolveOpticalBorderStops(colors, spec, frosted, darkTheme, borderColor, noBlurLook) ?: return this
    return if (stops.top == stops.bottom) {
        border(borderWidth, stops.top, shape)
    } else {
        border(
            width = borderWidth,
            brush = Brush.verticalGradient(colors = listOf(stops.top, stops.bottom)),
            shape = shape,
        )
    }
}

/** Low-saturation ambient artwork glow with a capped opacity; disabled under reduced transparency or motion. */
@Composable
fun Modifier.ambientHeroGlow(
    tint: Color = LocalRavenColors.current.crimson,
    alpha: Float = 0.14f,
    pageIndex: Int = 0,
): Modifier {
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    return drawWithCache {
        val glowBrush = ambientHeroGlowBrush(size, tint, alpha, reduceTransparency, motionReduced, pageIndex)
        onDrawBehind { glowBrush?.let { drawRect(brush = it) } }
    }
}

internal fun ambientHeroGlowCenterXFraction(pageIndex: Int): Float =
    0.68f + ((pageIndex % 3 + 3) % 3 - 1) * 0.08f

internal fun ambientHeroGlowBrush(
    size: Size,
    tint: Color?,
    alpha: Float,
    reduceTransparency: Boolean,
    motionReduced: Boolean = false,
    pageIndex: Int = 0,
): Brush? {
    val clampedAlpha = RavenMotion.clampAmbientGlowAlpha(alpha)
    if (reduceTransparency || motionReduced || tint == null || clampedAlpha <= 0f) return null

    return Brush.radialGradient(
        colors = listOf(
            tint.copy(alpha = clampedAlpha),
            tint.copy(alpha = clampedAlpha * 0.35f),
            Color.Transparent,
        ),
        center = Offset(x = size.width * ambientHeroGlowCenterXFraction(pageIndex), y = size.height * 0.18f),
        radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.85f,
    )
}
