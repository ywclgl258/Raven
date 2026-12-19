package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared Apple HIG inset-grouped card surface: G2 continuous squircle clip + floating ambient
 * occlusion shadow + [surface1][RavenExtendedColors.surface1] satin volume fill + 45-degree
 * dual-opposite specular bevel rim (crisp solid hairline under reduced transparency).
 */
@Composable
fun Modifier.ravenCardSurface(
    shape: Shape = RavenShapes.CardShape,
    container: Color = LocalRavenColors.current.surface1,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 0.55.dp,
): Modifier {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    val reduceTransparency = LocalReduceTransparency.current
    val useBevelRim = !reduceTransparency && borderColor == colors.hairline
    val shadowModifier = if (!reduceTransparency && container.alpha > 0.5f) {
        // Analytical Outline.Rounded avoids CPU polygon shadow triangulation on scrolling grids.
        val shadowShape = RoundedCornerShape(RavenShapes.CardRadius)
        val ambient = Color.Black.copy(alpha = if (darkTheme) 0.42f else 0.08f)
        val spot = Color.Black.copy(alpha = if (darkTheme) 0.56f else 0.12f)
        Modifier.graphicsLayer {
            shadowElevation = (if (darkTheme) 6.dp else 3.dp).toPx()
            this.shape = shadowShape
            clip = false
            ambientShadowColor = ambient
            spotShadowColor = spot
        }
    } else {
        Modifier
    }
    val satinSheen = if (!reduceTransparency && darkTheme) {
        val sheen = remember {
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.026f),
                0.38f to Color.Transparent,
                1f to Color.White.copy(alpha = 0.010f),
            )
        }
        Modifier.background(sheen, shape)
    } else {
        Modifier
    }
    val rimModifier = if (borderWidth <= 0.dp || borderColor == Color.Transparent) {
        Modifier
    } else if (useBevelRim) {
        val bevelBrush = remember(colors.lightRimTop, colors.hairline, darkTheme) {
            Brush.linearGradient(
                0f to if (darkTheme) Color.White.copy(alpha = 0.16f) else colors.lightRimTop,
                0.38f to colors.hairline,
                0.74f to colors.hairline.copy(alpha = colors.hairline.alpha * 0.45f),
                1f to if (darkTheme) Color.White.copy(alpha = 0.085f) else colors.hairline,
            )
        }
        Modifier.border(borderWidth, bevelBrush, shape)
    } else {
        val resolvedBorder = if (reduceTransparency && borderColor == colors.hairline) colors.outlineSubtle else borderColor
        Modifier.border(borderWidth, resolvedBorder, shape)
    }
    return this
        .then(shadowModifier)
        .clip(shape)
        .background(container, shape)
        .then(satinSheen)
        .then(rimModifier)
}
