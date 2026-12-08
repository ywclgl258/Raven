package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect

/**
 * Apple HIG inset grouped list row supporting optional leading icon badge, title, subtitle,
 * tabular value readout, trailing chevron, custom trailing slot, and destructive styling.
 */
@Composable
fun RavenGroupedRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMaxLines: Int = 2,
    value: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = LocalRavenColors.current.inkPrimary,
    iconContainerColor: Color = LocalRavenColors.current.surface2,
    showChevron: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    interactive: Boolean = onClick != null,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val isInteractive = enabled && interactive
    val rowBackdropColorState = animateColorAsState(
        targetValue = when {
            !isInteractive -> Color.Transparent
            pressed -> colors.surface2.copy(alpha = 0.72f)
            hovered || focused -> colors.surface2.copy(alpha = 0.42f)
            else -> Color.Transparent
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 120),
        label = "ravenGroupedRowPressHighlight",
    )

    val resolvedTitleColor = if (!enabled) colors.inkQuaternary else if (destructive) colors.error else colors.inkPrimary
    val resolvedIconTint = if (!enabled) colors.inkQuaternary else if (destructive) colors.error else iconTint
    val resolvedIconBg = if (destructive) colors.error.copy(alpha = 0.14f) else iconContainerColor
    val disabledSemantics = if (!enabled && !subtitle.isNullOrBlank()) {
        Modifier.semantics { disabled(); stateDescription = subtitle }
    } else {
        Modifier
    }
    val clickModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = { feedback.perform(RavenFeedbackEffect.TAP); onClick() },
        )
    } else {
        Modifier
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .drawBehind { val bg = rowBackdropColorState.value; if (bg != Color.Transparent) drawRect(bg) }
            .then(disabledSemantics)
            .then(clickModifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        val availableWidthDp = maxWidth.value
        val fontScale = LocalDensity.current.fontScale
        val metrics = resolveGroupedRowMetrics(availableWidthDp, fontScale)
        val stackValue = !value.isNullOrBlank() && shouldStackGroupedRowValue(value, availableWidthDp, fontScale)
        GroupedRowContent(
            icon = icon, resolvedIconTint = resolvedIconTint, resolvedIconBg = resolvedIconBg,
            destructive = destructive, metrics = metrics, title = title, subtitle = subtitle,
            resolvedTitleColor = resolvedTitleColor, enabled = enabled,
            subtitleMaxLines = subtitleMaxLines, value = value, stackValue = stackValue,
            trailingContent = trailingContent, showChevron = showChevron,
        )
    }
}
