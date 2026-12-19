package com.raven.app.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.ravenMenuTransformOrigin
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight

// -----------------------------------------------------------------------------
// RavenDropdownMenu & RavenDropdownMenuItem
// -----------------------------------------------------------------------------

/**
 * Raven HarmonyOS Dark floating popup menu (`Surface2`, `16dp` corners, `0.75dp` optical rim,
 * zero M3 tonal tint) replacing raw Material 3 `DropdownMenu`.
 */
@Composable
fun RavenDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 4.dp),
    @Suppress("UNUSED_PARAMETER") origin: TransformOrigin = ravenMenuTransformOrigin(),
    properties: PopupProperties = PopupProperties(focusable = true),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val containerColor = if (reduceTransparency) colors.frostedFallbackScrim else colors.surface2.copy(alpha = 0.94f)
    val borderStroke = BorderStroke(
        width = 0.75.dp,
        brush = Brush.linearGradient(
            0f to Color.White.copy(alpha = if (reduceTransparency) 0.14f else 0.36f),
            0.5f to colors.hairline,
            1f to Color.White.copy(alpha = if (reduceTransparency) 0.10f else 0.18f),
        ),
    )

    // Material3 DropdownMenu already drives its own anchor-aligned scale/fade transition; stacking
    // a second graphicsLayer scale on top caused double-scale deformation and offset drift.
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        properties = properties,
        shape = RavenShapes.CardShape,
        containerColor = containerColor,
        tonalElevation = 0.dp,
        shadowElevation = 12.dp,
        border = borderStroke,
        content = content,
    )
}

/**
 * Tactile, `>= 48dp` menu action row for [RavenDropdownMenu] with pointer-origin interactive
 * light, destructive styling, and [LocalRavenFeedback] haptic dispatch.
 */
@Composable
fun RavenDropdownMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    iconTint: Color = Color.Unspecified,
    destructive: Boolean = false,
    enabled: Boolean = true,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    val resolvedTextColor = when {
        !enabled -> colors.inkQuaternary
        destructive -> colors.error
        else -> colors.inkPrimary
    }
    val resolvedIconTint = when {
        !enabled -> colors.inkQuaternary
        iconTint != Color.Unspecified -> iconTint
        destructive -> colors.error
        else -> colors.inkSecondary
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 176.dp, minHeight = 48.dp)
            .ravenInteractiveLight(
                interactionSource = interactionSource,
                shape = RavenShapes.SmallShape,
                enabled = enabled,
                glowColor = colors.interactiveGlow,
                highlightAlpha = 0.05f,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onClick()
                },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = resolvedIconTint,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (destructive) FontWeight.Medium else FontWeight.Normal,
            ),
            color = resolvedTextColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailingContent != null) {
            trailingContent()
        }
    }
}
