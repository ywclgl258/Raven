package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            RavenIconButton(
                onClick = onOrganize,
                modifier = Modifier.size(48.dp),
                contentDescription = "整理到文件夹",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Folder,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            RavenIconButton(
                onClick = onAddToShelf,
                modifier = Modifier.size(48.dp),
                contentDescription = "加入片单",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.BookmarkAdd,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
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
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
