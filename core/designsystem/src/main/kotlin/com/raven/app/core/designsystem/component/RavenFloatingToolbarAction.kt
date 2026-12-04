package com.raven.app.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun RavenFloatingToolbarAction(action: RavenToolbarAction, showLabels: Boolean) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember(action.id) { MutableInteractionSource() }
    val tint = when {
        !action.enabled -> colors.inkTertiary
        action.destructive -> colors.error
        else -> colors.inkPrimary
    }
    val label = action.label.takeIf { showLabels && it.isNotBlank() }
    val description = action.contentDescription.takeIf { it.isNotBlank() && it != label }
    val descriptionModifier = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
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
            .then(descriptionModifier)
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
        Icon(action.icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        if (label != null) {
            Text(
                text = label,
                modifier = if (description == null) Modifier else Modifier.clearAndSetSemantics {},
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
