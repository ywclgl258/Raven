package com.raven.app.feature.library

import com.raven.app.core.model.SmartShelf

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenDropdownMenu
import com.raven.app.core.designsystem.component.RavenDropdownMenuItem
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.Shelf

@Composable
internal fun ShelfMenu(
    onEditClick: () -> Unit,
    onTogglePinClick: () -> Unit,
    onDeleteClick: (() -> Unit)?,
    shelf: Shelf,
) {
    val colors = LocalRavenColors.current
    var menuExpanded by remember(shelf.id) { mutableStateOf(false) }
    Box {
        RavenIconButton(
            onClick = { menuExpanded = true },
            modifier = Modifier
                .size(48.dp)
                .ravenBurstFeedback(trigger = shelf.isPinned, burstColor = colors.crimson)
                .testTag("shelf_card_more_${shelf.id}"),
            contentDescription = "片单更多操作",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.MoreVert,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
        RavenDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            RavenDropdownMenuItem(
                text = if (shelf.isPinned) "取消置顶" else "置顶片单",
                leadingIcon = if (shelf.isPinned) RavenIcons.Filled.PushPin else RavenIcons.Outlined.PushPin,
                iconTint = if (shelf.isPinned) colors.crimson else colors.inkSecondary,
                onClick = {
                    menuExpanded = false
                    onTogglePinClick()
                },
            )
            RavenDropdownMenuItem(
                text = "编辑片单",
                leadingIcon = RavenIcons.Outlined.Edit,
                onClick = {
                    menuExpanded = false
                    onEditClick()
                },
            )
            if (onDeleteClick != null) {
                RavenDropdownMenuItem(
                    text = "删除片单",
                    leadingIcon = RavenIcons.Outlined.DeleteOutline,
                    destructive = true,
                    onClick = {
                        menuExpanded = false
                        onDeleteClick()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmartShelfMenu(
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
    smart: SmartShelf,
) {
    val colors = LocalRavenColors.current
    var menuExpanded by remember(smart.id) { mutableStateOf(false) }
    Box {
        RavenIconButton(
            onClick = { menuExpanded = true },
            modifier = Modifier
                .size(48.dp)
                .testTag("smart_shelf_card_more_${smart.id}"),
            contentDescription = "智能片单更多操作",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.MoreVert,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
        RavenDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            RavenDropdownMenuItem(
                text = "编辑规则",
                leadingIcon = RavenIcons.Outlined.Edit,
                onClick = {
                    menuExpanded = false
                    onEditClick()
                },
            )
            RavenDropdownMenuItem(
                text = "删除智能片单",
                leadingIcon = RavenIcons.Outlined.DeleteOutline,
                destructive = true,
                onClick = {
                    menuExpanded = false
                    onDeleteClick()
                },
            )
        }
    }
}
