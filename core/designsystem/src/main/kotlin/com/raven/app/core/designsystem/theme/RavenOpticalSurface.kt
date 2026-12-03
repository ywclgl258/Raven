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

/** Optical gradient stops, rim alphas and blur radius for a [RavenMaterialTier]. */
@Immutable
data class RavenMaterialSpec(
    val topAlpha: Float,
    val bottomAlpha: Float,
    val rimTopAlpha: Float,
    val rimBottomAlpha: Float,
    val blurRadius: Dp,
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
    val darkTheme = LocalRavenDarkTheme.current
    val spec = RavenMotion.materialSpec(tier)
    return clip(shape)
        .opticalBackground(colors, shape, spec, frosted, darkTheme)
        .opticalBorder(colors, shape, spec, frosted, darkTheme, borderColor, borderWidth)
}

/** Draws the standalone background of a frosted surface. */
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
)

/** Draws a separate frosted backdrop layer beneath [content]. */
@Composable
fun RavenFrostedBox(
    modifier: Modifier = Modifier,
    shape: Shape = RavenShapes.CardShape,
    reduceTransparency: Boolean = LocalReduceTransparency.current,
    blurRadius: Dp = RavenMotion.DefaultFrostBlurRadius,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 1.dp,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val frosted = RavenMotion.supportsOpticalFrost(reduceTransparency)
    val darkTheme = LocalRavenDarkTheme.current
    val spec = RavenMotion.materialSpec(tier)
    Box(
        modifier = modifier.clip(shape)
            .opticalBorder(colors, shape, spec, frosted, darkTheme, borderColor, borderWidth),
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

private fun Modifier.opticalBackground(
    colors: RavenExtendedColors,
    shape: Shape,
    spec: RavenMaterialSpec,
    frosted: Boolean,
    darkTheme: Boolean,
): Modifier {
    if (!frosted) return background(colors.frostedFallbackScrim, shape)

    val topAlpha = if (darkTheme) spec.topAlpha else spec.topAlpha.coerceAtLeast(0.92f)
    val bottomAlpha = if (darkTheme) spec.bottomAlpha else spec.bottomAlpha.coerceAtLeast(0.92f)
    return background(
        brush = Brush.verticalGradient(
            colors = listOf(colors.surface2.copy(alpha = topAlpha), colors.surface1.copy(alpha = bottomAlpha)),
        ),
        shape = shape,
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
): Modifier {
    if (borderWidth <= 0.dp || borderColor == Color.Transparent) return this
    if (!frosted) return border(borderWidth, borderColor, shape)

    val rimColor = if (darkTheme) RavenColors.OpticalRim else colors.inkPrimary
    return border(
        width = borderWidth,
        brush = Brush.verticalGradient(
            colors = listOf(rimColor.copy(alpha = spec.rimTopAlpha), rimColor.copy(alpha = spec.rimBottomAlpha)),
        ),
        shape = shape,
    )
}

/** Low-saturation ambient artwork glow with a capped opacity. */
@Composable
fun Modifier.ambientHeroGlow(
    tint: Color = LocalRavenColors.current.crimson,
    alpha: Float = 0.14f,
): Modifier {
    val reduceTransparency = LocalReduceTransparency.current
    return drawWithCache {
        val glowBrush = ambientHeroGlowBrush(size, tint, alpha, reduceTransparency)
        onDrawBehind { glowBrush?.let { drawRect(brush = it) } }
    }
}

internal fun ambientHeroGlowBrush(
    size: Size,
    tint: Color?,
    alpha: Float,
    reduceTransparency: Boolean,
): Brush? {
    val clampedAlpha = RavenMotion.clampAmbientGlowAlpha(alpha)
    if (reduceTransparency || tint == null || clampedAlpha <= 0f) return null

    return Brush.radialGradient(
        colors = listOf(
            tint.copy(alpha = clampedAlpha),
            tint.copy(alpha = clampedAlpha * 0.35f),
            Color.Transparent,
        ),
        center = Offset(x = size.width * 0.68f, y = size.height * 0.18f),
        radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.85f,
    )
}
