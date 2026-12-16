package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenDropdownMenu
import com.raven.app.core.designsystem.component.RavenDropdownMenuItem
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind

@Composable
internal fun FavoriteTagIcon(
    fav: FavoriteItem,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RavenShapes.ControlShape)
            .background(colors.surface2),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (fav.kind == FavoriteKind.AUTHOR) {
                RavenIcons.Outlined.Person
            } else {
                RavenIcons.Outlined.Tag
            },
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Trailing actions of a media favorite row: selection badge, or add-to-shelf + remove buttons. */
@Composable
internal fun FavoriteMediaRowTrailing(
    selectionMode: Boolean,
    selected: Boolean,
    onAddToShelf: () -> Unit,
    onRemove: () -> Unit,
    onOrganize: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    if (selectionMode) {
        SelectCheckBadge(selected = selected)
    } else {
        var menuExpanded by remember { mutableStateOf(false) }
        Box {
            RavenIconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(48.dp),
                contentDescription = "更多操作",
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
                    text = "整理到文件夹",
                    leadingIcon = RavenIcons.Outlined.Folder,
                    onClick = {
                        menuExpanded = false
                        onOrganize()
                    },
                )
                RavenDropdownMenuItem(
                    text = "加入片单",
                    leadingIcon = RavenIcons.Outlined.BookmarkAdd,
                    onClick = {
                        menuExpanded = false
                        onAddToShelf()
                    },
                )
                RavenDropdownMenuItem(
                    text = "取消收藏",
                    leadingIcon = RavenIcons.Outlined.DeleteOutline,
                    destructive = true,
                    onClick = {
                        menuExpanded = false
                        onRemove()
                    },
                )
            }
        }
    }
}

/** Tag / Author / Character favorite row (favorites that are not playable media). */
@Composable
internal fun FavoriteTagRow(
    fav: FavoriteItem,
    siteLabel: String,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .ravenCardSurface()
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FavoriteTagIcon(fav)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = fav.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenStatusPill(text = fav.kind.displayLabel())
                Text(
                    text = "$siteLabel · ${formatRelativeTime(fav.addedAt)}",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkSecondary,
                )
            }
        }
        if (selectionMode) {
            SelectCheckBadge(selected = selected)
        } else {
            RavenIconButton(
                onClick = onRemove,
                modifier = Modifier.size(48.dp),
                contentDescription = "取消收藏",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.DeleteOutline,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
