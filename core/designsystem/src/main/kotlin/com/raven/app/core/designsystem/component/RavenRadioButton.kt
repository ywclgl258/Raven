package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ravenSpringPress
import kotlin.math.abs

private val RadioOuterSize = 20.dp
private val RadioRingStrokeWidth = 1.5.dp

/**
 * Custom-drawn HarmonyOS Dark precision radio button with fixed `1.5dp` outer ring, `10dp`
 * spring-scaled core dot, and interactive-only Crimson state halo (`hover` / `focus` / `press`).
 */
@Composable
fun RavenRadioButton(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val showStateHalo = enabled && (isHovered || isFocused || isPressed)

    val targetScale = if (selected) 1f else 0f
    val dotScaleState = animateFloatAsState(
        targetValue = targetScale,
        animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
        label = "ravenRadioDotScale",
    )
    val ringColor by animateColorAsState(
        targetValue = when {
            !enabled && selected -> colors.crimson.copy(alpha = 0.42f)
            !enabled -> colors.hairline
            isFocused -> colors.inkPrimary.copy(alpha = 0.88f)
            selected -> colors.crimson
            else -> colors.controlStroke
        },
        animationSpec = if (motionReduced) snap() else tween(RavenMotion.CHIP_TRANSITION_DURATION_MS),
        label = "ravenRadioRingColor",
    )
    val isAnimating by remember(motionReduced, targetScale) {
        derivedStateOf { !motionReduced && abs(dotScaleState.value - targetScale) > 0.002f }
    }

    val interactiveModifier = if (onClick != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .selectable(
                selected = selected,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.RadioButton,
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                    onClick()
                },
            )
    } else {
        Modifier
    }

    Box(
        modifier = modifier.then(interactiveModifier),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(RadioOuterSize)
                .ravenMotionFrameRate(active = isAnimating),
        ) {
            drawRavenRadio(
                colors = colors,
                enabled = enabled,
                showStateHalo = showStateHalo,
                dotScale = dotScaleState.value.coerceIn(0f, 1.15f),
                ringColor = ringColor,
                reduceTransparency = reduceTransparency,
            )
        }
    }
}

private fun DrawScope.drawRavenRadio(
    colors: RavenExtendedColors,
    enabled: Boolean,
    showStateHalo: Boolean,
    dotScale: Float,
    ringColor: Color,
    reduceTransparency: Boolean,
) {
    val outerRadius = size.minDimension * 0.5f

    if (showStateHalo) {
        drawCircle(
            color = colors.crimson.copy(alpha = 0.16f),
            radius = outerRadius + 3.dp.toPx(),
            center = center,
        )
    }

    drawCircle(
        color = if (enabled) colors.surface2 else colors.surface1,
        radius = outerRadius - 0.75.dp.toPx(),
        center = center,
    )

    val strokePx = RadioRingStrokeWidth.toPx()
    drawCircle(
        color = ringColor,
        radius = outerRadius - strokePx * 0.5f,
        center = center,
        style = Stroke(width = strokePx),
    )

    if (dotScale > 0.01f) {
        val coreRadius = (size.minDimension * 0.25f) * dotScale
        drawCircle(
            color = if (enabled) colors.crimson else colors.crimson.copy(alpha = 0.45f),
            radius = coreRadius,
            center = center,
        )
        if (enabled && !reduceTransparency) {
            drawCircle(
                color = colors.inkPrimary.copy(alpha = 0.32f * dotScale.coerceIn(0f, 1f)),
                radius = coreRadius * 0.38f,
                center = Offset(center.x - coreRadius * 0.22f, center.y - coreRadius * 0.22f),
            )
        }
    }
}
