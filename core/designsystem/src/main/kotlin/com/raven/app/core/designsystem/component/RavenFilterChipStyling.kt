package com.raven.app.core.designsystem.component

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenExtendedColors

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
    borderColorState: State<Color>,
): Modifier = drawWithCache {
    val corner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
    val strokePx = 0.55.dp.toPx()
    val sheenBrush = if (!selected && enabled && !reduceTransparency) {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.038f), Color.Transparent))
    } else {
        null
    }
    val staticBrush = when {
        selected && !usesSharedHighlight && !reduceTransparency ->
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.38f), Color.Transparent))
        !selected && enabled && !reduceTransparency ->
            Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.16f),
                0.45f to Color.White.copy(alpha = 0.04f),
                1f to Color.White.copy(alpha = 0.08f),
            )
        else -> null
    }
    onDrawWithContent {
        sheenBrush?.let { drawRoundRect(brush = it, cornerRadius = corner) }
        drawContent()
        if (staticBrush != null) {
            drawRoundRect(brush = staticBrush, cornerRadius = corner, style = Stroke(strokePx))
        } else {
            val c = borderColorState.value
            if (c != Color.Transparent) {
                drawRoundRect(color = c, cornerRadius = corner, style = Stroke(strokePx))
            }
        }
    }
}
