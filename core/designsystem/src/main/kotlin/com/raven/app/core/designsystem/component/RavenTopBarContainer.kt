package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenDarkTheme
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenEasedGradient
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.ambientHeroGlow

/** Shared chrome for [RavenTopBar] and [RavenExpandableSearchTopBar]. */
@Composable
internal fun RavenTopBarContainer(
    modifier: Modifier = Modifier,
    frosted: Boolean = false,
    frostedFraction: Float? = null,
    frostedFractionProvider: (() -> Float)? = null,
    showBottomHairline: Boolean = true,
    applyStatusBarsPadding: Boolean = true,
    ambientTint: Color? = null,
    ambientGlowAlpha: Float = 0.12f,
    content: @Composable () -> Unit,
) {
    if (frostedFraction != null || frostedFractionProvider != null) {
        RavenAnimatedTopBarSurface(
            modifier = modifier,
            readFraction = {
                resolveTopBarFrostedFraction(frosted, frostedFractionProvider?.invoke() ?: frostedFraction)
            },
            showBottomHairline = showBottomHairline,
            applyStatusBarsPadding = applyStatusBarsPadding,
            ambientTint = ambientTint,
            ambientGlowAlpha = ambientGlowAlpha,
            content = content,
        )
    } else {
        RavenStaticTopBarSurface(
            modifier = modifier,
            frosted = frosted,
            showBottomHairline = showBottomHairline,
            applyStatusBarsPadding = applyStatusBarsPadding,
            ambientTint = ambientTint,
            ambientGlowAlpha = ambientGlowAlpha,
            content = content,
        )
    }
}

@Composable
private fun RavenStaticTopBarSurface(
    modifier: Modifier,
    frosted: Boolean,
    showBottomHairline: Boolean,
    applyStatusBarsPadding: Boolean,
    ambientTint: Color?,
    ambientGlowAlpha: Float,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    val reduceTransparency = LocalReduceTransparency.current
    val effectiveAmbientAlpha = resolveTopBarAmbientAlpha(
        ambientTintPresent = ambientTint != null,
        ambientGlowAlpha = ambientGlowAlpha,
        frostedFraction = null,
        frosted = frosted,
    )
    val showFeather = shouldRenderEdgeToEdgeFeather(reduceTransparency = reduceTransparency, enabled = frosted)
    val topStatusScrim = remember(colors.canvas) { topBarStatusFeather(colors.canvas) }
    val darkGlassBackdrop = remember(colors.surface1, colors.canvas) {
        RavenEasedGradient.vertical(
            listOf(
                colors.surface1.copy(alpha = 0.72f),
                colors.surface1.copy(alpha = 0.48f),
                colors.canvas.copy(alpha = 0.88f),
                colors.canvas.copy(alpha = 0.96f),
                colors.canvas,
            ),
        )
    }
    val ambientModifier = if (ambientTint != null && effectiveAmbientAlpha > 0.001f) {
        Modifier.ambientHeroGlow(tint = ambientTint, alpha = effectiveAmbientAlpha)
    } else {
        Modifier
    }

    val barBody: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxWidth().then(ambientModifier)) {
            if (showFeather && applyStatusBarsPadding) {
                Box(modifier = Modifier.matchParentSize().background(topStatusScrim))
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
                RavenTopBarBottomEdge(showBottomHairline, showFeather)
            }
        }
    }

    when {
        frosted && darkTheme && !reduceTransparency -> Box(
            modifier = modifier.fillMaxWidth().background(darkGlassBackdrop),
        ) {
            barBody()
        }
        frosted -> RavenFrostedBox(
            modifier = modifier.fillMaxWidth(),
            shape = RectangleShape,
            reduceTransparency = reduceTransparency,
            borderWidth = 0.dp,
            borderColor = Color.Transparent,
            tier = RavenMaterialTier.REGULAR,
        ) {
            barBody()
        }
        else -> Box(modifier = modifier.fillMaxWidth().background(colors.canvas)) {
            barBody()
        }
    }
}

@Composable
private fun RavenTopBarBottomEdge(showBottomHairline: Boolean, showFeather: Boolean) {
    val colors = LocalRavenColors.current
    val bottomSpecularHairline = rememberTopBarHairline()
    val bottomSoftFeather = remember(colors.canvas) {
        Brush.verticalGradient(listOf(colors.canvas.copy(alpha = 0.24f), Color.Transparent))
    }
    when {
        showBottomHairline && showFeather -> Box(
            modifier = Modifier.fillMaxWidth().height(0.5.dp).background(bottomSpecularHairline),
        )
        showBottomHairline -> HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        showFeather -> Box(
            modifier = Modifier.fillMaxWidth().height(8.dp).background(bottomSoftFeather),
        )
    }
}

@Composable
internal fun rememberTopBarHairline(): Brush {
    val colors = LocalRavenColors.current
    return remember(colors.hairline, colors.lightRimTop) {
        Brush.horizontalGradient(listOf(colors.hairline, colors.lightRimTop, colors.hairline))
    }
}

internal fun topBarStatusFeather(canvas: Color): Brush =
    Brush.verticalGradient(listOf(canvas.copy(alpha = 0.44f), Color.Transparent))
