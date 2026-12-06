package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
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
) {
        RavenFilterChipImpl(label, selected, onClick, modifier, leadingIcon, enabled, onLongClick, onDismiss, null, null)
}

@Composable
private fun RavenFilterChipImpl(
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
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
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
    val borderColor by animateColorAsState(
        resolveFilterChipBorderColor(colors, enabled, selected),
        colorSpec,
        label = "ravenChipBorderColor",
    )
    val clickModifier = Modifier.filterChipClickModifier(selected, enabled, interactionSource, onLongClick) {
        feedback.perform(if (!selected) RavenFeedbackEffect.TAB_SWITCH else RavenFeedbackEffect.TAP)
        onClick()
    }
    val chipRimModifier = Modifier.filterChipRimModifier(
        colors, enabled, selected, usesSharedHighlight, reduceTransparency, borderColor,
    )
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .ravenSpringPress(interactionSource = interactionSource, enabled = enabled)
            .then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 34.dp)
                .ravenHighlightTarget(
                    state = if (usesSharedHighlight) highlightState else null,
                    key = if (usesSharedHighlight) highlightKey else null,
                )
                .clip(RavenShapes.PillShape)
                .drawBehind {
                    val bg = containerColorState.value
                    if (bg != Color.Transparent) drawRect(bg)
                }
                .then(chipRimModifier)
                .padding(
                    start = 14.dp,
                    end = if (onDismiss != null) 4.dp else 14.dp,
                    top = if (onDismiss != null) 1.dp else 7.dp,
                    bottom = if (onDismiss != null) 1.dp else 7.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, contentDescription = null, tint = contentColor, modifier = Modifier.size(16.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onDismiss != null) {
                FilterChipDismissButton(label = label, tint = contentColor, enabled = enabled, onDismiss = onDismiss)
            }
        }
    }
}

@Composable
private fun FilterChipDismissButton(
    label: String,
    tint: Color,
    enabled: Boolean,
    onDismiss: () -> Unit,
) {
    val feedback = LocalRavenFeedback.current
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .semantics { contentDescription = "移除 $label" }
            .clickable(enabled = enabled, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onDismiss()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(RavenIcons.Outlined.Close, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
    }
}

private fun resolveFilterChipContainerColor(
    colors: RavenExtendedColors,
    enabled: Boolean,
    selected: Boolean,
    usesSharedHighlight: Boolean,
): Color = when {
    !enabled -> colors.surface1.copy(alpha = 0.5f)
    selected && usesSharedHighlight -> Color.Transparent
    selected -> colors.primaryCtaContainer
    usesSharedHighlight -> colors.surface1.copy(alpha = 0.72f)
    else -> colors.surface1
}

private fun resolveFilterChipContentColor(
    colors: RavenExtendedColors,
    enabled: Boolean,
    selected: Boolean,
): Color = when {
    !enabled -> colors.inkTertiary
    selected -> colors.primaryCtaInk
    else -> colors.inkPrimary
}

private fun resolveFilterChipBorderColor(
    colors: RavenExtendedColors,
    enabled: Boolean,
    selected: Boolean,
): Color = when {
    selected -> Color.Transparent
    !enabled -> colors.hairline.copy(alpha = 0.5f)
    else -> colors.lightRimTop.copy(alpha = 0.14f)
}

private fun Modifier.filterChipClickModifier(
    selected: Boolean,
    enabled: Boolean,
    interactionSource: MutableInteractionSource,
    onLongClick: (() -> Unit)?,
    onClick: () -> Unit,
): Modifier = if (onLongClick == null) {
    selectable(
        selected = selected,
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        role = Role.Tab,
        onClick = onClick,
    )
} else {
    this
        .combinedClickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Tab,
            onLongClick = onLongClick,
            onClick = onClick,
        )
        .semantics { this.selected = selected }
}

private fun Modifier.filterChipRimModifier(
    colors: RavenExtendedColors,
    enabled: Boolean,
    selected: Boolean,
    usesSharedHighlight: Boolean,
    reduceTransparency: Boolean,
    borderColor: Color,
): Modifier = when {
    selected && !usesSharedHighlight && !reduceTransparency -> border(
        width = 0.5.dp,
        brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.Transparent)),
        shape = RavenShapes.PillShape,
    )
    !selected && enabled && !reduceTransparency -> border(
        width = 0.5.dp,
        brush = Brush.verticalGradient(listOf(colors.lightRimTop, colors.hairline)),
        shape = RavenShapes.PillShape,
    )
    else -> border(0.5.dp, borderColor, RavenShapes.PillShape)
}

/**
 * Horizontally scrollable row of [RavenFilterChip] options backed by a shared spring-gliding
 * highlight pill ([RavenHighlightContainer]) and dynamic horizontal edge fade.
 */
@Composable
fun <T> RavenFilterChipRow(
    items: List<T>,
    selectedItem: T?,
    labelProvider: (T) -> String,
    onItemSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    keyProvider: ((T) -> Any)? = null,
    iconProvider: ((T) -> ImageVector?)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    listState: LazyListState = rememberLazyListState(),
) {
    val colors = LocalRavenColors.current
    val activeKey: Any? = selectedItem?.let { item -> keyProvider?.invoke(item) ?: item }

    RavenHighlightContainer(
        activeKey = activeKey,
        shape = RavenShapes.PillShape,
        containerColor = colors.primaryCtaContainer,
        borderColor = colors.lightRimTop,
        borderWidth = 0.5.dp,
        modifier = modifier
            .fillMaxWidth()
            .ravenHorizontalEdgeFade(listState = listState),
    ) { highlightState ->
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items = items, key = keyProvider) { item ->
                val itemKey: Any? = keyProvider?.invoke(item) ?: item
                RavenFilterChipImpl(
                    label = labelProvider(item), selected = item == selectedItem,
                    onClick = { onItemSelected(item) }, modifier = Modifier,
                    leadingIcon = iconProvider?.invoke(item), enabled = true,
                    onLongClick = null, onDismiss = null, highlightState = highlightState, highlightKey = itemKey,
                )
            }
        }
    }
}
