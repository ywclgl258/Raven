package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight

/**
 * Obsidian filter pill chip with HarmonyOS gravity spring response, pointer-origin interactive
 * light, and guaranteed `>= 48dp` interactive touch bounds.
 */
@Composable
fun RavenFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    /** Optional long-press action; `null` preserves the original selectable-only behavior. */
    onLongClick: (() -> Unit)? = null,
) {
    RavenFilterChipImpl(
        label = label,
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        leadingIcon = leadingIcon,
        enabled = enabled,
        onLongClick = onLongClick,
        highlightState = null,
        highlightKey = null,
    )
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
        tween<Color>(
            durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        )
    }

    val containerColor by animateColorAsState(
        targetValue = resolveFilterChipContainerColor(colors, enabled, selected, usesSharedHighlight),
        animationSpec = colorSpec,
        label = "ravenChipContainerColor",
    )
    val contentColor by animateColorAsState(
        targetValue = resolveFilterChipContentColor(colors, enabled, selected),
        animationSpec = colorSpec,
        label = "ravenChipContentColor",
    )
    val borderColor by animateColorAsState(
        targetValue = resolveFilterChipBorderColor(colors, enabled, selected),
        animationSpec = colorSpec,
        label = "ravenChipBorderColor",
    )
    val elevation by animateDpAsState(
        targetValue = if (selected && enabled && !usesSharedHighlight) 4.dp else 0.dp,
        animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
        label = "ravenChipElevation",
    )

    val clickModifier = filterChipClickModifier(
        selected = selected,
        enabled = enabled,
        interactionSource = interactionSource,
        onLongClick = onLongClick,
        onClick = {
            feedback.perform(
                if (!selected) RavenFeedbackEffect.TAB_SWITCH else RavenFeedbackEffect.TAP,
            )
            onClick()
        },
    )
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .ravenSquashPress(interactionSource = interactionSource, enabled = enabled)
            .ravenBurstFeedback(trigger = selected, burstColor = colors.crimson, enabled = enabled)
            .then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        val chipRimModifier = filterChipRimModifier(
            colors = colors,
            enabled = enabled,
            selected = selected,
            usesSharedHighlight = usesSharedHighlight,
            reduceTransparency = reduceTransparency,
            borderColor = borderColor,
        )
        Row(
            modifier = Modifier
                .heightIn(min = 34.dp)
                .ravenHighlightTarget(
                    state = if (usesSharedHighlight) highlightState else null,
                    key = if (usesSharedHighlight) highlightKey else null,
                )
                .graphicsLayer {
                    shadowElevation = elevation.toPx()
                    shape = RavenShapes.PillShape
                    clip = true
                }
                .clip(RavenShapes.PillShape)
                .background(containerColor)
                .ravenInteractiveLight(
                    interactionSource = interactionSource,
                    shape = RavenShapes.PillShape,
                    enabled = enabled && !selected,
                    glowColor = colors.interactiveGlow,
                )
                .then(chipRimModifier)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(16.dp),
                )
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
        }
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

private fun filterChipClickModifier(
    selected: Boolean,
    enabled: Boolean,
    interactionSource: MutableInteractionSource,
    onLongClick: (() -> Unit)?,
    onClick: () -> Unit,
): Modifier = if (onLongClick == null) {
    Modifier.selectable(
        selected = selected,
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        role = Role.Tab,
        onClick = onClick,
    )
} else {
    Modifier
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

private fun filterChipRimModifier(
    colors: RavenExtendedColors,
    enabled: Boolean,
    selected: Boolean,
    usesSharedHighlight: Boolean,
    reduceTransparency: Boolean,
    borderColor: Color,
): Modifier = when {
    selected && !usesSharedHighlight && !reduceTransparency -> Modifier.border(
        width = 0.5.dp,
        brush = Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = 0.45f), Color.Transparent),
        ),
        shape = RavenShapes.PillShape,
    )
    !selected && enabled && !reduceTransparency -> Modifier.border(
        width = 0.5.dp,
        brush = Brush.verticalGradient(
            colors = listOf(colors.lightRimTop, colors.hairline),
        ),
        shape = RavenShapes.PillShape,
    )
    else -> Modifier.border(0.5.dp, borderColor, RavenShapes.PillShape)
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
            items(
                items = items,
                key = keyProvider,
            ) { item ->
                val itemKey: Any? = keyProvider?.invoke(item) ?: item
                RavenFilterChipImpl(
                    label = labelProvider(item),
                    selected = item == selectedItem,
                    leadingIcon = iconProvider?.invoke(item),
                    onClick = { onItemSelected(item) },
                    modifier = Modifier,
                    enabled = true,
                    onLongClick = null,
                    highlightState = highlightState,
                    highlightKey = itemKey,
                )
            }
        }
    }
}
