package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress

/** Primary action button with press feedback and inline loading and result indicators. */
@Composable
fun RavenPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    success: Boolean = false,
    size: RavenButtonSize = RavenButtonSize.Medium,
    variant: RavenPrimaryButtonVariant = RavenPrimaryButtonVariant.Crimson,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    failure: Boolean = false,
    contentPadding: PaddingValues? = null,
    maxLines: Int = 1,
    content: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val interactive = enabled && !loading
    val (containerColor, contentColor) = ravenPrimaryButtonColors(variant, interactive, success, isHovered || isFocused)

    Button(
        onClick = {
            feedback.perform(RavenFeedbackEffect.TAP)
            onClick()
        },
        enabled = interactive,
        interactionSource = interactionSource,
        shape = RavenShapes.ButtonShape,
        border = ravenPrimaryButtonBorder(variant, interactive, isFocused, success),
        contentPadding = contentPadding ?: PaddingValues(size.horizontalPadding, size.verticalPadding),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = containerColor,
            disabledContentColor = contentColor,
        ),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .widthIn(max = RavenLayout.ButtonMaxWidth)
            .heightIn(min = size.minHeight)
            .semantics { if (loading) contentDescription = "$text，加载中" }
            .ravenSpringPress(interactionSource = interactionSource, enabled = interactive)
            .ravenInteractiveLight(interactionSource, RavenShapes.ButtonShape, interactive, colors.interactiveGlow),
    ) {
        if (content == null) {
            RavenButtonContent(
                text = text,
                loading = loading,
                success = success,
                leadingIcon = leadingIcon,
                trailingIcon = trailingIcon,
                iconSize = size.iconSize,
                indicatorColor = contentColor,
                fontWeight = FontWeight.SemiBold,
                failure = failure,
                maxLines = maxLines,
            )
        } else {
            content()
        }
    }
}

@Composable
private fun ravenPrimaryButtonColors(
    variant: RavenPrimaryButtonVariant,
    interactive: Boolean,
    success: Boolean,
    emphasized: Boolean,
): Pair<Color, Color> {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val (baseContainer, ink) = when {
        success -> colors.success to colors.canvas
        !interactive -> colors.surface3 to colors.inkTertiary
        variant == RavenPrimaryButtonVariant.Cta -> colors.primaryCtaContainer to colors.primaryCtaInk
        else -> colors.crimsonFill to colors.inkPrimary
    }
    val targetContainer = if (interactive && emphasized) baseContainer.copy(alpha = 0.92f) else baseContainer
    if (motionReduced) return targetContainer to ink

    val colorSpec = tween<Color>(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
    val containerColor by animateColorAsState(targetContainer, colorSpec, label = "ravenPrimaryButtonContainer")
    val contentColor by animateColorAsState(ink, colorSpec, label = "ravenPrimaryButtonContent")
    return containerColor to contentColor
}

@Composable
private fun ravenPrimaryButtonBorder(
    variant: RavenPrimaryButtonVariant,
    interactive: Boolean,
    focused: Boolean,
    success: Boolean,
): BorderStroke? {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    if (!interactive) return if (success) null else BorderStroke(0.5.dp, colors.hairline)
    if (focused) return BorderStroke(1.5.dp, colors.inkPrimary.copy(alpha = 0.85f))
    if (reduceTransparency) return null

    val top = if (variant == RavenPrimaryButtonVariant.Cta) Color.White.copy(alpha = 0.36f) else colors.lightRimTop
    return BorderStroke(0.75.dp, Brush.verticalGradient(listOf(top, colors.lightRimBottom)))
}
