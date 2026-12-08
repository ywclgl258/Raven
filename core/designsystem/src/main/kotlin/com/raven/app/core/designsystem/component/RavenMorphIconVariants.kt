package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphGlyph
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

/**
 * Convenience toggle icon pairing [RavenMorphIcon] with synchronized [activeTint] / [inactiveTint]
 * color transition and an optional, bounded 6% activation scale kick, respecting [LocalMotionReduced].
 */
@Composable
fun RavenMorphToggleIcon(
    active: Boolean,
    activeGlyph: RavenMorphGlyph,
    inactiveGlyph: RavenMorphGlyph,
    modifier: Modifier = Modifier,
    activeTint: Color = LocalRavenColors.current.crimson,
    inactiveTint: Color = LocalRavenColors.current.inkSecondary,
    size: Dp = 24.dp,
    strokeWidth: Dp = 2.dp,
    springPreset: MorphSpringPreset = MorphSpringPreset.SNAPPY,
    scaleKick: Boolean = true,
    contentDescription: String? = null,
) {
    val motionReduced = LocalMotionReduced.current
    val targetTint = if (active) activeTint else inactiveTint
    val scaleAnim = remember { Animatable(1f) }
    val kickTriggered = remember { booleanArrayOf(active) }

    LaunchedEffect(active, motionReduced, scaleKick) {
        if (motionReduced || !scaleKick) {
            scaleAnim.snapTo(1f)
            kickTriggered[0] = active
            return@LaunchedEffect
        }
        if (active && !kickTriggered[0]) {
            scaleAnim.animateTo(
                targetValue = 1.06f,
                animationSpec = tween(
                    durationMillis = 110,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
            scaleAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 160,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
        } else if (!active) {
            scaleAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 140,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
        }
        kickTriggered[0] = active
    }

    RavenMorphIcon(
        glyph = if (active) activeGlyph else inactiveGlyph,
        tint = targetTint,
        modifier = modifier.graphicsLayer {
            val s = scaleAnim.value
            scaleX = s
            scaleY = s
        },
        size = size,
        strokeWidth = strokeWidth,
        springPreset = springPreset,
        contentDescription = contentDescription,
        targetTint = targetTint,
    )
}

/**
 * Interactive icon button wrapping [RavenIconButton] (`>= 48dp` touch target, haptics, hover/focus
 * borders, and spring press) with a morphing [RavenMorphIcon].
 */
@Composable
fun RavenMorphIconButton(
    glyph: RavenMorphGlyph,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = CircleShape,
    containerColor: Color = Color.Transparent,
    tint: Color = LocalRavenColors.current.inkPrimary,
    iconSize: Dp = 22.dp,
    strokeWidth: Dp = 2.dp,
    springPreset: MorphSpringPreset = MorphSpringPreset.SNAPPY,
) {
    RavenIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        containerColor = containerColor,
        contentColor = tint,
        contentDescription = contentDescription,
    ) {
        RavenMorphIcon(
            glyph = glyph,
            tint = LocalContentColor.current,
            size = iconSize,
            strokeWidth = strokeWidth,
            springPreset = springPreset,
            contentDescription = null,
        )
    }
}
