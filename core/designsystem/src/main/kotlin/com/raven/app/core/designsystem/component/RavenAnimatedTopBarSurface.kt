package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun RavenAnimatedTopBarSurface(
    modifier: Modifier,
    readFraction: () -> Float,
    showBottomHairline: Boolean,
    applyStatusBarsPadding: Boolean,
    ambientTint: Color?,
    ambientGlowAlpha: Float,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val showFeather = shouldRenderEdgeToEdgeFeather(reduceTransparency)
    val bottomSpecularHairline = rememberTopBarHairline()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawTopBarBackdrop(
                colors = colors,
                reduceTransparency = reduceTransparency,
                showStatusFeather = showFeather && applyStatusBarsPadding,
                ambientTint = ambientTint,
                ambientGlowAlpha = ambientGlowAlpha,
                readFraction = readFraction,
            ),
    ) {
        content()
        if (showBottomHairline) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .graphicsLayer { alpha = readFraction() }
                    .then(
                        if (showFeather) Modifier.background(bottomSpecularHairline)
                        else Modifier.background(colors.hairline),
                    ),
            )
        }
    }
}

private fun Modifier.drawTopBarBackdrop(
    colors: RavenExtendedColors,
    reduceTransparency: Boolean,
    showStatusFeather: Boolean,
    ambientTint: Color?,
    ambientGlowAlpha: Float,
    readFraction: () -> Float,
): Modifier = drawWithCache {
    val spec = RavenMotion.materialSpec(RavenMaterialTier.THIN)
    val frostedBrush = if (reduceTransparency) {
        null
    } else {
        Brush.verticalGradient(
            listOf(colors.surface2.copy(alpha = spec.topAlpha), colors.surface1.copy(alpha = spec.bottomAlpha)),
        )
    }
    val featherBrush = if (showStatusFeather) topBarStatusFeather(colors.canvas) else null
    val clampedAmbientMax = RavenMotion.clampAmbientGlowAlpha(ambientGlowAlpha)
    val ambientBrush = if (ambientTint != null && clampedAmbientMax > 0.001f) {
        Brush.radialGradient(
            colors = listOf(
                ambientTint.copy(alpha = clampedAmbientMax),
                ambientTint.copy(alpha = clampedAmbientMax * 0.35f),
                Color.Transparent,
            ),
            center = Offset(x = size.width * 0.68f, y = size.height * 0.18f),
            radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.85f,
        )
    } else {
        null
    }
    onDrawBehind {
        // Read the scroll fraction in the draw phase so scrolling does not recompose the bar.
        val resolvedFraction = readFraction()
        if (resolvedFraction <= 0.001f) return@onDrawBehind
        if (frostedBrush != null) {
            drawRect(brush = frostedBrush, alpha = resolvedFraction)
        } else {
            drawRect(color = colors.frostedFallbackScrim, alpha = resolvedFraction)
        }
        featherBrush?.let { drawRect(brush = it, alpha = resolvedFraction) }
        ambientBrush?.let { drawRect(brush = it, alpha = resolvedFraction) }
    }
}
