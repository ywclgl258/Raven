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
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = metrics.horizontalPadding, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                RavenGroupedRowIconBadge(icon, resolvedIconTint, resolvedIconBg, destructive, metrics.iconBadgeSize, metrics.iconSize)
                Spacer(modifier = Modifier.width(8.dp))
            }
            RavenGroupedRowLabels(title, subtitle, resolvedTitleColor, enabled, subtitleMaxLines, if (stackValue) value else null)
            RavenGroupedRowTrailing(if (stackValue) null else value, metrics, trailingContent, showChevron)
        }
    }
}

@Composable
private fun RavenGroupedRowTrailing(
    inlineValue: String?,
    metrics: RavenGroupedRowMetrics,
    trailingContent: (@Composable () -> Unit)?,
    showChevron: Boolean,
) {
    val colors = LocalRavenColors.current
    if (!inlineValue.isNullOrBlank()) {
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = inlineValue,
            style = MaterialTheme.typography.bodyMedium.tabular(),
            color = colors.inkSecondary,
            maxLines = 2,
            modifier = Modifier.widthIn(max = metrics.maxValueWidth),
        )
    }
    if (trailingContent != null) {
        Spacer(modifier = Modifier.width(8.dp))
        trailingContent()
    }
    if (showChevron) {
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = RavenIcons.AutoMirrored.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.inkQuaternary,
            modifier = Modifier.size(metrics.chevronSize),
        )
    }
}

@Composable
internal fun RavenGroupedRowIconBadge(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    destructive: Boolean = false,
    badgeSize: Dp = 32.dp,
    iconSize: Dp = 18.dp,
) {
    val colors = LocalRavenColors.current
    val border = if (destructive) colors.error.copy(alpha = 0.35f) else colors.hairline
    Box(
        modifier = Modifier
            .size(badgeSize)
            .clip(RavenShapes.ControlShape)
            .background(iconBg)
            .border(0.5.dp, border, RavenShapes.ControlShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
internal fun RowScope.RavenGroupedRowLabels(
    title: String,
    subtitle: String?,
    titleColor: Color,
    enabled: Boolean,
    subtitleMaxLines: Int,
    stackedValue: String? = null,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = titleColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) colors.inkSecondary else colors.inkQuaternary,
                maxLines = subtitleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!stackedValue.isNullOrBlank()) {
            Text(
                text = stackedValue,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = colors.inkSecondary,
                maxLines = 2,
            )
        }
    }
}
