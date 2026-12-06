package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress

/**
 * Unified HarmonyOS icon button with guaranteed `>= 48dp` touch target, circular/squircle shape,
 * pointer-origin interactive light, gravity spring press, and dual-channel [ravenFocusRing].
 */
@Composable
fun RavenIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = CircleShape,
    containerColor: Color = Color.Transparent,
    contentColor: Color = LocalRavenColors.current.inkPrimary,
    contentDescription: String? = null,
    visualSize: Dp? = null,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val motionReduced = LocalMotionReduced.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()

    val targetContainer = when {
        !enabled -> if (containerColor == Color.Transparent) Color.Transparent else colors.surface2.copy(alpha = 0.5f)
        isHovered || isFocused -> liftContainerBy6Percent(containerColor, colors.inkPrimary)
        else -> containerColor
    }
    val resolvedContainer by animateColorAsState(
        targetValue = targetContainer,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
        },
        label = "ravenIconButtonContainer",
    )
    val hoverBorder = if (enabled && isHovered && !isFocused) Modifier.border(0.75.dp, colors.hairline, shape) else Modifier
    val focusModifier = Modifier.ravenFocusRing(focused = enabled && isFocused, shape = shape, enabled = enabled)
    val lightModifier = Modifier.ravenInteractiveLight(interactionSource, shape, enabled, colors.interactiveGlow)
    val fullSurfaceModifier = if (visualSize == null) {
        Modifier.then(focusModifier).clip(shape).background(resolvedContainer, shape).then(hoverBorder).then(lightModifier)
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .ravenIconButtonTouchGuard(modifier)
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .then(fullSurfaceModifier)
            .semantics { if (!contentDescription.isNullOrBlank()) this.contentDescription = contentDescription }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = { feedback.perform(RavenFeedbackEffect.TAP); onClick() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        RavenIconButtonVisualSurface(
            visualSize = visualSize,
            shape = shape,
            containerColor = resolvedContainer,
            contentColor = if (enabled) contentColor else colors.inkQuaternary,
            modifier = hoverBorder.then(lightModifier),
            outerModifier = focusModifier,
            content = content,
        )
    }
}

/** Convenience overload for [RavenIconButton] taking an [ImageVector] directly. */
@Composable
fun RavenIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = CircleShape,
    containerColor: Color = Color.Transparent,
    tint: Color = LocalRavenColors.current.inkPrimary,
    iconSize: Dp = 22.dp,
    visualSize: Dp? = null,
) {
    RavenIconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        containerColor = containerColor,
        contentColor = tint,
        contentDescription = contentDescription,
        visualSize = visualSize,
    ) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(iconSize))
    }
}
