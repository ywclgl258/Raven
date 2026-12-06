package com.raven.app.core.designsystem.component

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect

/**
 * Accessible context-menu wrapper combining long-press gesture with an explicit single-pointer
 * overflow trigger button (WCAG 2.5.7) and delegating presentation to adaptive [RavenMenu].
 */
@Composable
fun RavenContextMenu(
    actions: List<RavenMenuAction>,
    modifier: Modifier = Modifier,
    title: String? = null,
    onClick: (() -> Unit)? = null,
    triggerContentDescription: String = "更多操作",
    showTriggerButton: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    var expanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f, fill = false)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onLongClickLabel = triggerContentDescription,
                    onClick = { onClick?.invoke() },
                    onLongClick = {
                        if (actions.isNotEmpty()) {
                            feedback.perform(RavenFeedbackEffect.LONG_PRESS)
                            expanded = true
                        }
                    },
                ),
        ) {
            content()
        }
        Box {
            if (showTriggerButton && actions.isNotEmpty()) {
                RavenIconButton(
                    icon = RavenIcons.Outlined.MoreVert,
                    contentDescription = triggerContentDescription,
                    onClick = { expanded = true },
                    tint = colors.inkSecondary,
                    iconSize = 18.dp,
                )
            }
            RavenMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                actions = actions,
                title = title,
            )
        }
    }
}
