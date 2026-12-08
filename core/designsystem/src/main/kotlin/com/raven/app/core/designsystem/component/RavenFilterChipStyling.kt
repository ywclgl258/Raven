package com.raven.app.core.designsystem.component

import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes

internal fun resolveFilterChipContainerColor(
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

internal fun resolveFilterChipContentColor(
    colors: RavenExtendedColors,
    enabled: Boolean,
    selected: Boolean,
): Color = when {
    !enabled -> colors.inkTertiary
    selected -> colors.primaryCtaInk
    else -> colors.inkPrimary
}

internal fun resolveFilterChipBorderColor(
    colors: RavenExtendedColors,
    enabled: Boolean,
    selected: Boolean,
): Color = when {
    selected -> Color.Transparent
    !enabled -> colors.hairline.copy(alpha = 0.5f)
    else -> colors.lightRimTop.copy(alpha = 0.14f)
}

internal fun Modifier.filterChipClickModifier(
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

internal fun Modifier.filterChipRimModifier(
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
