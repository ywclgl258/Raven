package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared Apple HIG inset-grouped card surface: clip + [surface1][RavenExtendedColors.surface1]
 * fill + subtle top-lit bevel rim (`0.75dp` specular gradient in standard mode, crisp solid
 * hairline under reduced transparency). Single source of truth across Library, Profile, Settings,
 * and sheet cards.
 */
@Composable
fun Modifier.ravenCardSurface(
    shape: Shape = RavenShapes.CardShape,
    container: Color = LocalRavenColors.current.surface1,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 0.75.dp,
): Modifier {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val useBevelRim = !reduceTransparency && borderColor == colors.hairline
    val rimModifier = if (borderWidth <= 0.dp || borderColor == Color.Transparent) {
        Modifier
    } else if (useBevelRim) {
        val bevelBrush = remember(colors.lightRimTop, colors.hairline, colors.lightRimBottom) {
            Brush.verticalGradient(
                0f to colors.lightRimTop,
                0.30f to colors.hairline,
                1f to colors.lightRimBottom,
            )
        }
        Modifier.border(borderWidth, bevelBrush, shape)
    } else {
        val resolvedBorder = if (reduceTransparency && borderColor == colors.hairline) colors.outlineSubtle else borderColor
        Modifier.border(borderWidth, resolvedBorder, shape)
    }
    return clip(shape)
        .background(container, shape)
        .then(rimModifier)
}
