package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.tabular

/**
 * HarmonyOS Design inset grouped container (`Surface1`, `16dp` corners, vertical specular rim).
 * Use inside settings screens, preferences sheets, and single-screen form sheets instead of
 * chained `AlertDialog` workflows.
 */
@Composable
fun RavenGroupedSection(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val sectionRimBrush = remember(colors.lightRimTop, colors.lightRimBottom, colors.hairline, reduceTransparency) {
        if (reduceTransparency) {
            Brush.verticalGradient(colors = listOf(colors.hairline, colors.hairline))
        } else {
            Brush.verticalGradient(colors = listOf(colors.lightRimTop, colors.hairline, colors.lightRimBottom))
        }
    }
    val topSpecularLine = remember(colors.lightRimTop) {
        Brush.horizontalGradient(
            colors = listOf(Color.Transparent, colors.lightRimTop, Color.Transparent),
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .semantics { heading() },
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RavenShapes.CardShape)
                .background(colors.surface1)
                .border(0.5.dp, sectionRimBrush, RavenShapes.CardShape),
        ) {
            if (!reduceTransparency) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 0.5.dp, max = 0.5.dp)
                        .background(topSpecularLine),
                )
            }
            content()
        }

        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkTertiary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

/**
 * Crisp `0.5dp` Apple HIG inset hairline divider between rows inside [RavenGroupedSection].
 */
@Composable
fun RavenGroupedDivider(
    modifier: Modifier = Modifier,
    insetWithIcon: Boolean = false,
) {
    val colors = LocalRavenColors.current
    HorizontalDivider(
        modifier = modifier.padding(start = if (insetWithIcon) 60.dp else 16.dp),
        thickness = 0.5.dp,
        color = colors.hairline,
    )
}

/**
 * Apple HIG inset grouped list row supporting optional leading icon badge, title, subtitle,
 * tabular value readout, trailing chevron, custom trailing slot, and destructive styling.
 */
@Composable
fun RavenGroupedRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMaxLines: Int = 3,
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
    val rowBackdropColor by animateColorAsState(
        targetValue = when {
            !isInteractive -> Color.Transparent
            pressed -> colors.surface2.copy(alpha = 0.72f)
            hovered || focused -> colors.surface2.copy(alpha = 0.42f)
            else -> Color.Transparent
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 120),
        label = "ravenGroupedRowPressHighlight",
    )
    val iconScaleState = animateFloatAsState(
        targetValue = if (pressed && isInteractive) 1.08f else 1.0f,
        animationSpec = if (motionReduced) snap() else RavenMotion.responsiveSpringSpec(),
        label = "ravenGroupedRowIconScale",
    )

    val resolvedTitleColor = when {
        !enabled -> colors.inkTertiary
        destructive -> colors.error
        else -> colors.inkPrimary
    }
    val resolvedIconTint = when {
        !enabled -> colors.inkTertiary
        destructive -> colors.error
        else -> iconTint
    }
    val resolvedIconBg = when {
        destructive -> colors.error.copy(alpha = 0.14f)
        else -> iconContainerColor
    }

    val clickModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            },
        )
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(rowBackdropColor)
            .ravenInteractiveLight(
                interactionSource = interactionSource,
                shape = androidx.compose.ui.graphics.RectangleShape,
                enabled = isInteractive,
                glowColor = colors.interactiveGlow,
                highlightAlpha = 0.04f,
            )
            .then(clickModifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            RavenGroupedRowIconBadge(
                icon = icon,
                iconTint = resolvedIconTint,
                iconBg = resolvedIconBg,
                destructive = destructive,
                iconScaleState = iconScaleState,
            )
            Spacer(modifier = Modifier.width(12.dp))
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = resolvedTitleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) colors.inkSecondary else colors.inkTertiary,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (!value.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 148.dp),
            )
        }

        if (trailingContent != null) {
            Spacer(modifier = Modifier.width(10.dp))
            trailingContent()
        }

        if (showChevron) {
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = RavenIcons.AutoMirrored.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun RavenGroupedRowIconBadge(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    destructive: Boolean,
    iconScaleState: State<Float>,
) {
    val colors = LocalRavenColors.current
    val iconBadgeGradient = Brush.verticalGradient(
        colors = listOf(
            iconBg,
            if (destructive) colors.error.copy(alpha = 0.08f) else colors.surface1,
        ),
    )
    val iconBadgeBorder = Brush.verticalGradient(
        colors = if (destructive) {
            listOf(colors.error.copy(alpha = 0.35f), colors.error.copy(alpha = 0.10f))
        } else {
            listOf(colors.lightRimTop, colors.hairline)
        },
    )
    Box(
        modifier = Modifier
            .size(32.dp)
            .graphicsLayer {
                val s = iconScaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(RavenShapes.ControlShape)
            .background(iconBadgeGradient)
            .border(
                width = 0.5.dp,
                brush = iconBadgeBorder,
                shape = RavenShapes.ControlShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * Full-row toggleable switch row designed for [RavenGroupedSection].
 */
@Composable
fun RavenGroupedSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = LocalRavenColors.current.inkPrimary,
    iconContainerColor: Color = LocalRavenColors.current.surface2,
    enabled: Boolean = true,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    RavenGroupedRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        iconTint = iconTint,
        iconContainerColor = iconContainerColor,
        enabled = enabled,
        interactionSource = interactionSource,
        interactive = true,
        modifier = modifier
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch,
                onValueChange = { nextChecked ->
                    feedback.perform(
                        if (nextChecked) RavenFeedbackEffect.TOGGLE_ON else RavenFeedbackEffect.TOGGLE_OFF,
                    )
                    onCheckedChange(nextChecked)
                },
            ),
        trailingContent = {
            Box(
                modifier = Modifier.ravenBurstFeedback(
                    trigger = checked,
                    burstColor = colors.crimson,
                    enabled = enabled,
                ),
                contentAlignment = Alignment.Center,
            ) {
                RavenSwitch(
                    checked = checked,
                    onCheckedChange = null,
                    enabled = enabled,
                    interactionSource = interactionSource,
                )
            }
        },
    )
}

/**
 * Grouped slider row with live tabular value readout for playback speed, seek step, brightness,
 * and reader crop controls inside [RavenGroupedSection].
 */
@Composable
fun RavenGroupedSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueLabel: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = LocalRavenColors.current.inkPrimary,
    iconContainerColor: Color = LocalRavenColors.current.surface2,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RavenShapes.ControlShape)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(iconContainerColor, colors.surface1),
                            ),
                        )
                        .border(
                            width = 0.5.dp,
                            brush = Brush.verticalGradient(
                                colors = listOf(colors.lightRimTop, colors.hairline),
                            ),
                            shape = RavenShapes.ControlShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (enabled) iconTint else colors.inkTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) colors.inkPrimary else colors.inkTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (enabled) colors.inkSecondary else colors.inkTertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelLarge.tabular(),
                color = if (enabled) colors.inkPrimary else colors.inkTertiary,
                maxLines = 1,
            )
        }

        RavenSlider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            onValueChangeFinished = {
                feedback.perform(RavenFeedbackEffect.TAP)
                onValueChangeFinished?.invoke()
            },
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = title
                    stateDescription = valueLabel
                },
        )
    }
}
