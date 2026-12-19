package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * v4.0 media HUD chrome surface: Clear glass at THIN tier over full-bleed media/page content.
 * Features consume this design-system chrome instead of assembling glass modifiers ad hoc;
 * [brightBackdrop] triggers the 35% dimming layer over bright artwork or paper pages.
 */
@Composable
fun Modifier.ravenMediaHudSurface(
    brightBackdrop: Boolean = false,
    shape: Shape = RectangleShape,
    borderWidth: Dp = 0.dp,
): Modifier {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val borderColor = when {
        borderWidth <= 0.dp -> Color.Transparent
        reduceTransparency -> colors.outlineSubtle
        else -> colors.lightRimTop
    }
    return ravenFrostedSurface(
        shape = shape,
        borderColor = borderColor,
        borderWidth = borderWidth,
        tier = RavenMaterialTier.THIN,
        variant = RavenGlassVariant.Clear,
        brightBackdrop = brightBackdrop,
    )
}

/**
 * v4.0 floating Clear Liquid Glass container for media player and reader HUD overlays (play orb,
 * speed/skip pills, header action cluster, scrub preview). Centralizes Clear variant, refraction
 * radius, 45-degree specular rim, and reduced-transparency fallback inside `:core:designsystem`.
 */
@Composable
fun RavenMediaHudGlass(
    modifier: Modifier = Modifier,
    shape: Shape = RavenShapes.PillShape,
    tier: RavenMaterialTier = RavenMaterialTier.THIN,
    brightBackdrop: Boolean = false,
    accentBorderColor: Color? = null,
    borderWidth: Dp = 1.dp,
    refractionCornerRadius: Dp = 32.dp,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    RavenGlassSurface(
        modifier = modifier,
        variant = RavenGlassVariant.Clear,
        tier = tier,
        shape = shape,
        brightBackdrop = brightBackdrop,
        borderColor = accentBorderColor ?: if (reduceTransparency) colors.outlineSubtle else colors.lightRimTop,
        borderWidth = borderWidth,
        contentAlignment = contentAlignment,
        refractionCornerRadius = refractionCornerRadius,
        content = content,
    )
}