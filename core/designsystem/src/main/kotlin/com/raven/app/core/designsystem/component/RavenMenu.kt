package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.rememberRavenWindowWidthDp

/**
 * Action descriptor for [RavenMenu] and [RavenContextMenu].
 * Destructive actions are automatically grouped at the bottom with a divider, `DeleteOutline`
 * default icon, and `errorFill` tint for colorblind dual-channel distinction.
 */
@Immutable
data class RavenMenuAction(
    val label: String,
    val icon: ImageVector? = null,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/** Returns `true` when overlays (`Popover` / `Menu` / `ContextMenu`) must degrade to [RavenBottomSheet]. */
fun shouldDegradeOverlayToSheet(windowWidthDp: Int): Boolean =
    windowWidthDp < RavenLayout.BREAKPOINT_MD_DP

internal fun partitionMenuActions(actions: List<RavenMenuAction>): Pair<List<RavenMenuAction>, List<RavenMenuAction>> =
    actions.partition { !it.destructive }

/**
 * Adaptive menu surface: uses [RavenDropdownMenu] on `>= 600dp` and degrades to
 * [RavenBottomSheet] on `< 600dp`, isolating destructive actions into a bottom group.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RavenMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    actions: List<RavenMenuAction>,
    modifier: Modifier = Modifier,
    title: String? = null,
    offset: DpOffset = DpOffset(0.dp, 4.dp),
) {
    if (!expanded || actions.isEmpty()) return
    val useSheet = shouldDegradeOverlayToSheet(rememberRavenWindowWidthDp())

    if (useSheet) {
        RavenBottomSheet(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            title = title,
        ) {
            MenuActionGroups(actions = actions, onDismissRequest = onDismissRequest)
        }
    } else {
        RavenDropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            offset = offset,
        ) {
            MenuActionGroups(actions = actions, onDismissRequest = onDismissRequest)
        }
    }
}

@Composable
private fun ColumnScope.MenuActionGroups(
    actions: List<RavenMenuAction>,
    onDismissRequest: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val (regularActions, destructiveActions) = partitionMenuActions(actions)

    regularActions.forEach { action ->
        RavenDropdownMenuItem(
            text = action.label,
            leadingIcon = action.icon,
            destructive = false,
            enabled = action.enabled,
            onClick = {
                onDismissRequest()
                action.onClick()
            },
        )
    }

    if (regularActions.isNotEmpty() && destructiveActions.isNotEmpty()) {
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            thickness = 0.5.dp,
            color = colors.hairline,
        )
    }

    destructiveActions.forEach { action ->
        RavenDropdownMenuItem(
            text = action.label,
            leadingIcon = action.icon ?: RavenIcons.Outlined.DeleteOutline,
            iconTint = colors.errorFill,
            destructive = true,
            enabled = action.enabled,
            onClick = {
                onDismissRequest()
                action.onClick()
            },
        )
    }
}
