package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress

/**
 * Single action item displayed inside [RavenFloatingToolbar].
 */
@Immutable
data class RavenToolbarAction(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val contentDescription: String = label,
    val onClick: () -> Unit,
)

/**
 * Floating frosted pill toolbar (`RavenFrostedBox` + `PillShape` + `LightRimTop` + `>= 48dp` actions)
 * designed for batch library organization, quick floating controls, and selection action bars.
 */
@Composable
fun RavenFloatingToolbar(
    actions: List<RavenToolbarAction>,
    modifier: Modifier = Modifier,
    selectedCount: Int? = null,
    onClearSelection: (() -> Unit)? = null,
    showLabels: Boolean = true,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current

    RavenFloatingToolbar(modifier = modifier) {
        if (selectedCount != null && selectedCount > 0) {
            Row(
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.crimson.copy(alpha = 0.16f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "已选 $selectedCount",
                    style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.crimson,
                    maxLines = 1,
                )
            }
            if (onClearSelection != null) {
                RavenIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "取消选择",
                    onClick = onClearSelection,
                    tint = colors.inkSecondary,
                    iconSize = 18.dp,
                )
            }
            Box(
                modifier = Modifier
                    .width(0.5.dp)
                    .height(22.dp)
                    .background(colors.hairline),
            )
        }

        actions.forEach { action ->
            val interactionSource = remember(action.id) { MutableInteractionSource() }
            val tint = when {
                !action.enabled -> colors.inkTertiary
                action.destructive -> colors.error
                else -> colors.inkPrimary
            }
            Row(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .ravenSpringPress(interactionSource = interactionSource, enabled = action.enabled)
                    .clip(CircleShape)
                    .ravenInteractiveLight(
                        interactionSource = interactionSource,
                        shape = CircleShape,
                        enabled = action.enabled,
                        glowColor = colors.interactiveGlow,
                    )
                    .semantics { contentDescription = action.contentDescription }
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = action.enabled,
                        role = Role.Button,
                        onClick = {
                            feedback.perform(RavenFeedbackEffect.TAP)
                            action.onClick()
                        },
                    )
                    .padding(horizontal = if (showLabels) 12.dp else 10.dp)
                    .testTag("raven_floating_toolbar_action_${action.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
                if (showLabels && action.label.isNotBlank()) {
                    Text(
                        text = action.label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = tint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Slot-based floating frosted pill toolbar built on [RavenFrostedBox] with [RavenShapes.PillShape]
 * and [com.raven.app.core.designsystem.theme.RavenColors.LightRimTop] specular rim.
 */
@Composable
fun RavenFloatingToolbar(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current

    RavenFrostedBox(
        modifier = modifier.testTag("raven_floating_toolbar"),
        shape = RavenShapes.PillShape,
        reduceTransparency = reduceTransparency,
        borderColor = colors.lightRimTop,
        borderWidth = 0.75.dp,
        tier = RavenMaterialTier.THICK,
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}
