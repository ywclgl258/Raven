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
import com.raven.app.core.designsystem.theme.RavenEasedGradient
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ambientHeroGlowBrush
import com.raven.app.core.designsystem.theme.resolveOpticalBackdropAlphas

/**
 * Continuous zero-recomposition scroll-linked top chrome legibility veil spanning a multi-row
 * floating header (e.g. `RavenTopBar` + `RavenLanguageBar` / `BrowseMediaKindSelector`) as one
 * unbroken eased vertical gradient without internal horizontal seams or collapse black lines.
 */
@Composable
fun Modifier.ravenScrollLinkedTopScrim(
    readFraction: () -> Float,
): Modifier {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    val reduceTransparency = LocalReduceTransparency.current
    return this.drawWithCache {
        val gradient = if (reduceTransparency) {
            null
        } else if (darkTheme) {
            RavenEasedGradient.vertical(
                listOf(
                    colors.canvas.copy(alpha = 0.90f),
                    colors.canvas.copy(alpha = 0.64f),
                    colors.canvas.copy(alpha = 0.34f),
                    colors.canvas.copy(alpha = 0.10f),
                    Color.Transparent,
                ),
            )
        } else {
            RavenEasedGradient.vertical(
                listOf(
                    colors.surface2.copy(alpha = 0.95f),
                    colors.surface1.copy(alpha = 0.86f),
                    colors.canvas.copy(alpha = 0.52f),
                    colors.canvas.copy(alpha = 0.16f),
                    Color.Transparent,
                ),
            )
        }
        onDrawBehind {
            val raw = readFraction()
            val fraction = if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
            if (fraction <= 0.001f) return@onDrawBehind
            if (gradient != null) {
                drawRect(brush = gradient, alpha = fraction)
            } else {
                drawRect(color = colors.frostedFallbackScrim, alpha = fraction)
            }
        }
    }
}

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
        if (showBottomHairline && (!showFeather || !darkTheme)) {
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
    val spec = RavenMotion.materialSpec(RavenMaterialTier.REGULAR)
    val frostedBrush = if (reduceTransparency) {
        null
    } else if (darkTheme) {
        // iOS 26 scroll-edge legibility veil: protects status-bar & title contrast at top while
        // melting cleanly to 0% at the bottom edge so floating Liquid Glass capsules float free.
        RavenEasedGradient.vertical(
            listOf(
                colors.canvas.copy(alpha = 0.90f),
                colors.canvas.copy(alpha = 0.64f),
                colors.canvas.copy(alpha = 0.36f),
                colors.canvas.copy(alpha = 0.12f),
                Color.Transparent,
            ),
        )
    } else {
        val (topAlpha, bottomAlpha) = resolveOpticalBackdropAlphas(spec, darkTheme, noBlurLook)
        RavenEasedGradient.vertical(
            listOf(
                colors.surface3.copy(alpha = topAlpha),
                colors.surface2.copy(alpha = (topAlpha + bottomAlpha) * 0.5f),
                colors.surface1.copy(alpha = bottomAlpha),
                colors.canvas.copy(alpha = (bottomAlpha + 0.04f).coerceAtMost(0.96f)),
                colors.canvas.copy(alpha = bottomAlpha),
            ),
        )
    }
    val topSheenBrush = if (reduceTransparency || darkTheme) {
        null
    } else {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.24f),
            0.35f to Color.Transparent,
            1f to Color.White.copy(alpha = 0.084f),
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
            topSheenBrush?.let { drawRect(brush = it, alpha = resolvedFraction) }
        } else {
            drawRect(color = colors.frostedFallbackScrim, alpha = resolvedFraction)
            featherBrush?.let { drawRect(brush = it, alpha = resolvedFraction) }
        }
        ambientBrush?.let { drawRect(brush = it, alpha = resolvedFraction) }
    }
}
