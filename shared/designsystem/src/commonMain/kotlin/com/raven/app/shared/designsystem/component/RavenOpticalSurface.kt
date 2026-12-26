package com.raven.app.shared.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.LocalRavenDarkTheme
import com.raven.app.shared.designsystem.theme.LocalReduceTransparency
import com.raven.app.shared.designsystem.theme.PlatformOpticalRenderer
import com.raven.app.shared.designsystem.theme.RAVEN_BRIGHT_BACKDROP_DIM_ALPHA
import com.raven.app.shared.designsystem.theme.RAVEN_LIVE_BACKDROP_MAX_BLUR
import com.raven.app.shared.designsystem.theme.RavenExtendedColors
import com.raven.app.shared.designsystem.theme.RavenGlassVariant
import com.raven.app.shared.designsystem.theme.RavenMaterialSpec
import com.raven.app.shared.designsystem.theme.RavenMaterialTier
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.defaultMaterialTier
import com.raven.app.shared.designsystem.theme.resolveGlassRefractionUniforms
import com.raven.app.shared.designsystem.theme.resolveMaterialSpec

/**
 * Applies HarmonyOS v5.0 Immersive Light frosted surface styling (multi-stop tint, specular sheen,
 * and optical rim border). Degrades to opaque `frostedFallbackScrim` under reduced transparency.
 */
@Composable
fun Modifier.ravenFrostedSurface(
    shape: Shape = RavenShapes.CardShape,
    variant: RavenGlassVariant = RavenGlassVariant.Regular,
    tier: RavenMaterialTier = variant.defaultMaterialTier(),
    brightBackdrop: Boolean = false,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 1.dp,
): Modifier {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    val reduceTransparency = LocalReduceTransparency.current
    val spec = resolveMaterialSpec(tier, variant)
    return this
        .clip(shape)
        .opticalBackdropTint(colors, shape, spec, darkTheme, reduceTransparency, variant, brightBackdrop)
        .opticalSpecularSheen(active = !reduceTransparency, darkTheme = darkTheme)
        .opticalRimBorder(colors, shape, spec, darkTheme, reduceTransparency, borderColor, borderWidth)
}

/**
 * Standalone optical glass container keeping foreground [content] sharp while applying
 * Android API 33+ AGSL or Windows Skiko SkSL refraction/blur to its backdrop layer.
 */
@Composable
fun RavenOpticalSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RavenShapes.CardShape,
    variant: RavenGlassVariant = RavenGlassVariant.Regular,
    tier: RavenMaterialTier = variant.defaultMaterialTier(),
    brightBackdrop: Boolean = false,
    cornerRadius: Dp = RavenShapes.ControlRadius,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 1.dp,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    val reduceTransparency = LocalReduceTransparency.current
    val spec = resolveMaterialSpec(tier, variant)
    val renderer = remember(reduceTransparency) { PlatformOpticalRenderer(reduceTransparency) }
    val clampedBlur = spec.blurRadius.coerceAtMost(RAVEN_LIVE_BACKDROP_MAX_BLUR)

    Box(
        modifier = modifier.clip(shape),
        contentAlignment = contentAlignment,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .opticalShaderLayer(renderer, reduceTransparency, cornerRadius, clampedBlur, colors.lightRimTop)
                .opticalBackdropTint(colors, shape, spec, darkTheme, reduceTransparency, variant, brightBackdrop)
                .opticalSpecularSheen(active = !reduceTransparency, darkTheme = darkTheme)
                .opticalRimBorder(colors, shape, spec, darkTheme, reduceTransparency, borderColor, borderWidth),
        )
        content()
    }
}

private fun Modifier.opticalShaderLayer(
    renderer: PlatformOpticalRenderer,
    reduceTransparency: Boolean,
    cornerRadius: Dp,
    blurRadius: Dp,
    highlightColor: Color,
): Modifier {
    if (reduceTransparency || (!renderer.supportsRuntimeShader && !renderer.supportsNativeBlur)) {
        return this
    }
    return graphicsLayer {
        val uniforms = resolveGlassRefractionUniforms(
            width = size.width,
            height = size.height,
            cornerRadiusPx = cornerRadius.toPx(),
            highlightColor = highlightColor,
            blurRadiusPx = blurRadius.toPx(),
        )
        renderEffect = renderer.resolveRenderEffect(uniforms)
    }
}

private fun Modifier.opticalBackdropTint(
    colors: RavenExtendedColors,
    shape: Shape,
    spec: RavenMaterialSpec,
    darkTheme: Boolean,
    reduceTransparency: Boolean,
    variant: RavenGlassVariant,
    brightBackdrop: Boolean,
): Modifier {
    if (reduceTransparency) return background(colors.frostedFallbackScrim, shape)
    val topAlpha = if (darkTheme) spec.topAlpha else spec.topAlpha.coerceAtLeast(0.88f)
    val bottomAlpha = if (darkTheme) spec.bottomAlpha else spec.bottomAlpha.coerceAtLeast(0.92f)
    val base = if (darkTheme) {
        background(
            brush = Brush.verticalGradient(
                0f to colors.surface1.copy(alpha = topAlpha),
                0.5f to colors.canvas.copy(alpha = (topAlpha + bottomAlpha) * 0.5f),
                1f to colors.canvas.copy(alpha = bottomAlpha),
            ),
            shape = shape,
        ).background(
            brush = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.06f),
                0.55f to Color.White.copy(alpha = 0.025f),
                1f to Color.White.copy(alpha = 0.04f),
            ),
            shape = shape,
        )
    } else {
        background(
            brush = Brush.verticalGradient(
                0f to colors.surface3.copy(alpha = topAlpha),
                0.5f to colors.surface2.copy(alpha = topAlpha),
                1f to colors.surface1.copy(alpha = bottomAlpha),
            ),
            shape = shape,
        )
    }
    val dimAlpha = if (variant == RavenGlassVariant.Clear && brightBackdrop) {
        RAVEN_BRIGHT_BACKDROP_DIM_ALPHA
    } else {
        0f
    }
    return if (dimAlpha > 0f) base.background(colors.canvas.copy(alpha = dimAlpha), shape) else base
}

private fun Modifier.opticalSpecularSheen(active: Boolean, darkTheme: Boolean): Modifier {
    if (!active) return this
    return drawWithCache {
        val topHorizon = Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (darkTheme) 0.09f else 0.24f),
            0.30f to Color.White.copy(alpha = if (darkTheme) 0.02f else 0.06f),
            0.60f to Color.Transparent,
        )
        val diagonalGleam = Brush.linearGradient(
            0f to Color.White.copy(alpha = if (darkTheme) 0.07f else 0.16f),
            0.36f to Color.Transparent,
            0.74f to Color.Transparent,
            1f to Color.White.copy(alpha = if (darkTheme) 0.05f else 0.10f),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        )
        onDrawBehind {
            drawRect(brush = topHorizon, blendMode = BlendMode.Plus)
            drawRect(brush = diagonalGleam, blendMode = BlendMode.Plus)
        }
    }
}

private fun Modifier.opticalRimBorder(
    colors: RavenExtendedColors,
    shape: Shape,
    spec: RavenMaterialSpec,
    darkTheme: Boolean,
    reduceTransparency: Boolean,
    borderColor: Color,
    borderWidth: Dp,
): Modifier {
    if (borderWidth <= 0.dp || borderColor == Color.Transparent) return this
    if (reduceTransparency) return border(borderWidth, colors.controlStroke, shape)
    val top = if (borderColor == colors.hairline) {
        if (darkTheme) colors.lightRimTop else colors.inkPrimary.copy(alpha = spec.rimTopAlpha)
    } else {
        borderColor.copy(alpha = (borderColor.alpha + 0.14f).coerceAtMost(1f))
    }
    val bottom = if (borderColor == colors.hairline) {
        if (darkTheme) colors.lightRimBottom else colors.inkPrimary.copy(alpha = spec.rimBottomAlpha)
    } else {
        borderColor
    }
    val sideFade = top.copy(alpha = (bottom.alpha * 0.28f).coerceAtLeast(0.03f))
    return border(
        width = borderWidth,
        brush = Brush.linearGradient(
            0f to top,
            0.38f to sideFade,
            0.72f to sideFade,
            1f to bottom,
        ),
        shape = shape,
    )
}
