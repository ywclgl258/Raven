package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenDarkTheme
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ambientHeroGlowBrush
import com.raven.app.core.designsystem.theme.resolveOpticalBackdropAlphas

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
    val darkTheme = LocalRavenDarkTheme.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val noBlurLook = !RavenMotion.supportsNativeBlur(reduceTransparency = reduceTransparency)
    val showFeather = shouldRenderEdgeToEdgeFeather(reduceTransparency)
    val bottomSpecularHairline = rememberTopBarHairline()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawTopBarBackdrop(
                colors = colors,
                darkTheme = darkTheme,
                noBlurLook = noBlurLook,
                reduceTransparency = reduceTransparency,
                motionReduced = motionReduced,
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
    darkTheme: Boolean,
    noBlurLook: Boolean,
    reduceTransparency: Boolean,
    motionReduced: Boolean,
    showStatusFeather: Boolean,
    ambientTint: Color?,
    ambientGlowAlpha: Float,
    readFraction: () -> Float,
): Modifier = drawWithCache {
    val spec = RavenMotion.materialSpec(RavenMaterialTier.THIN)
    val frostedBrush = if (reduceTransparency) {
        null
    } else {
        val (topAlpha, bottomAlpha) = resolveOpticalBackdropAlphas(spec, darkTheme, noBlurLook)
        Brush.verticalGradient(
            listOf(colors.surface2.copy(alpha = topAlpha), colors.surface1.copy(alpha = bottomAlpha)),
        )
    }
    val featherBrush = if (showStatusFeather) topBarStatusFeather(colors.canvas) else null
    val ambientBrush = ambientHeroGlowBrush(size, ambientTint, ambientGlowAlpha, reduceTransparency, motionReduced)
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
