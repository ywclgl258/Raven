package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import com.raven.app.core.designsystem.theme.ravenSpringPress

/**
 * Obsidian filter pill chip with vertical `>= 48dp` touch bounds (preserving `8dp` horizontal
 * spacing), optional long-press, and optional independent trailing dismiss button.
 */
@Composable
fun RavenFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    trailingIcon: ImageVector? = null,
) {
    RavenFilterChipImpl(
        label, selected, onClick, modifier, leadingIcon, enabled, onLongClick, onDismiss,
        highlightState = null, highlightKey = null, trailingIcon = trailingIcon,
    )
}

@Composable
internal fun RavenFilterChipImpl(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    leadingIcon: ImageVector?,
    enabled: Boolean,
    onLongClick: (() -> Unit)?,
    onDismiss: (() -> Unit)?,
    highlightState: RavenHighlightState?,
    highlightKey: Any?,
    trailingIcon: ImageVector? = null,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val usesSharedHighlight = highlightState != null && highlightKey != null && !motionReduced
    val colorSpec = if (motionReduced) {
        snap<Color>()
    } else {
        tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
    }
    val containerColorState = animateColorAsState(
        resolveFilterChipContainerColor(colors, enabled, selected, usesSharedHighlight),
        colorSpec,
        label = "ravenChipContainerColor",
    )
    val contentColor by animateColorAsState(
        resolveFilterChipContentColor(colors, enabled, selected),
        colorSpec,
        label = "ravenChipContentColor",
    )
    val borderColorState = animateColorAsState(
        resolveFilterChipBorderColor(colors, enabled, selected),
        colorSpec,
        label = "ravenChipBorderColor",
    )
    val clickModifier = Modifier.filterChipClickModifier(selected, enabled, interactionSource, onLongClick) {
        feedback.perform(if (!selected) RavenFeedbackEffect.TAB_SWITCH else RavenFeedbackEffect.TAP)
        onClick()
    }
    val chipRimModifier = Modifier.filterChipRimModifier(
        colors, enabled, selected, usesSharedHighlight, reduceTransparency, borderColorState,
    )
    FilterChipContent(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .then(clickModifier),
        label = label,
        selected = selected,
        isFocused = isFocused,
        contentColor = contentColor,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        onDismiss = onDismiss,
        containerColorState = containerColorState,
        chipRimModifier = chipRimModifier,
        highlightState = highlightState,
        highlightKey = highlightKey,
        usesSharedHighlight = usesSharedHighlight,
    )
}

@Composable
private fun FilterChipContent(
    modifier: Modifier,
    label: String,
    selected: Boolean,
    isFocused: Boolean,
    contentColor: Color,
    leadingIcon: ImageVector?,
    trailingIcon: ImageVector?,
    enabled: Boolean,
    onDismiss: (() -> Unit)?,
    containerColorState: State<Color>,
    chipRimModifier: Modifier,
    highlightState: RavenHighlightState?,
    highlightKey: Any?,
    usesSharedHighlight: Boolean,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 34.dp)
                .ravenFocusRing(focused = isFocused && enabled, shape = RavenShapes.PillShape, enabled = enabled)
                .ravenHighlightTarget(
                    state = if (usesSharedHighlight) highlightState else null,
                    key = if (usesSharedHighlight) highlightKey else null,
                )
                .then(
                    if (selected && enabled && !usesSharedHighlight) {
                        Modifier.graphicsLayer {
                            shadowElevation = 5.dp.toPx()
                            shape = RavenShapes.PillShape
                            clip = true
                            ambientShadowColor = Color.Black.copy(alpha = 0.36f)
                            spotShadowColor = Color.Black.copy(alpha = 0.48f)
                        }
                    } else {
                        Modifier.clip(RavenShapes.PillShape)
                    },
                )
                .drawBehind {
                    val bg = containerColorState.value
                    if (bg != Color.Transparent) drawRect(bg)
                }
                .then(chipRimModifier)
                .padding(
                    start = if (trailingIcon == null) 14.dp else 10.dp,
                    end = when {
                        onDismiss != null -> 4.dp
                        trailingIcon != null -> 8.dp
                        else -> 14.dp
                    },
                    top = if (onDismiss != null) 1.dp else 7.dp,
                    bottom = if (onDismiss != null) 1.dp else 7.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (trailingIcon == null) 6.dp else 4.dp),
        ) {
            FilterChipIcon(leadingIcon, contentColor)
            Text(
                text = label,
                modifier = if (trailingIcon != null) Modifier.weight(1f, fill = false) else Modifier,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FilterChipIcon(trailingIcon, contentColor)
            if (onDismiss != null) {
                FilterChipDismissButton(label = label, tint = contentColor, enabled = enabled, onDismiss = onDismiss)
            }
        }
    }
}

@Composable
private fun FilterChipIcon(icon: ImageVector?, tint: Color) {
    if (icon != null) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
}

@Composable
private fun FilterChipDismissButton(
    label: String,
    tint: Color,
    enabled: Boolean,
    onDismiss: () -> Unit,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    Box(
        modifier = Modifier
            .ravenTouchTarget(minSize = 48.dp)
            .size(32.dp)
            .ravenFocusRing(focused = isFocused && enabled, shape = CircleShape, enabled = enabled)
            .clip(CircleShape)
            .semantics { contentDescription = "移除 $label" }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onDismiss()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(RavenIcons.Outlined.Close, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
    }
}
