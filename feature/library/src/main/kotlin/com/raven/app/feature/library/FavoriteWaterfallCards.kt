package com.raven.app.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenDropdownMenu
import com.raven.app.core.designsystem.component.RavenDropdownMenuItem
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaItem

@Composable
internal fun FavoriteMediaWaterfallCard(
    fav: FavoriteItem,
    mediaItem: MediaItem,
    siteLabel: String,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAddToShelf: () -> Unit,
    onRemove: () -> Unit,
    onOrganize: () -> Unit = {},
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("favorites_waterfall_card_${fav.compositeKey}"),
    ) {
        if (fav.kind == FavoriteKind.VIDEO) {
            RavenVideoCard(
                item = mediaItem,
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
                onLongClick = onLongClick,
                subtitleOverride = "$siteLabel · ${formatRelativeTime(fav.addedAt)}",
            )
        } else {
            RavenGalleryCard(
                item = mediaItem,
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
                onLongClick = onLongClick,
                badgeText = siteLabel,
            )
        }
        if (selectionMode) {
            SelectCheckBadge(
                selected = selected,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp),
            )
        } else {
            FavoriteCoverMenuButton(
                fav = fav,
                onOrganize = onOrganize,
                onAddToShelf = onAddToShelf,
                onRemove = onRemove,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

@Composable
private fun FavoriteCoverMenuButton(
    fav: FavoriteItem,
    onOrganize: () -> Unit,
    onAddToShelf: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    var menuExpanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        RavenIconButton(
            icon = RavenIcons.Outlined.MoreVert,
            contentDescription = "更多操作",
            onClick = { menuExpanded = true },
            modifier = Modifier.testTag("favorites_waterfall_more_${fav.compositeKey}"),
            containerColor = colors.badgeBackdrop,
            tint = colors.inkPrimary,
            iconSize = 16.dp,
            visualSize = 30.dp,
        )
        FavoriteCoverDropdownMenu(
            fav = fav,
            expanded = menuExpanded,
            onDismiss = { menuExpanded = false },
            onOrganize = onOrganize,
            onAddToShelf = onAddToShelf,
            onRemove = onRemove,
        )
    }
}

@Composable
private fun FavoriteCoverDropdownMenu(
    fav: FavoriteItem,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onOrganize: () -> Unit,
    onAddToShelf: () -> Unit,
    onRemove: () -> Unit,
) {
    RavenDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        RavenDropdownMenuItem(
            text = "整理到文件夹",
            leadingIcon = RavenIcons.Outlined.Folder,
            onClick = {
                onDismiss()
                onOrganize()
            },
            modifier = Modifier.testTag("favorites_waterfall_organize_${fav.compositeKey}"),
        )
        RavenDropdownMenuItem(
            text = "加入片单",
            leadingIcon = RavenIcons.Outlined.BookmarkAdd,
            onClick = {
                onDismiss()
                onAddToShelf()
            },
            modifier = Modifier.testTag("favorites_waterfall_shelf_${fav.compositeKey}"),
        )
        RavenDropdownMenuItem(
            text = "取消收藏",
            leadingIcon = RavenIcons.Outlined.DeleteOutline,
            destructive = true,
            onClick = {
                onDismiss()
                onRemove()
            },
            modifier = Modifier.testTag("favorites_waterfall_delete_${fav.compositeKey}"),
        )
    }
}
