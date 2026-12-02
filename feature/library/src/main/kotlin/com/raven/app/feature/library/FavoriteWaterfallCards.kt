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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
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
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("favorites_waterfall_card_${fav.compositeKey}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (fav.kind == FavoriteKind.VIDEO) {
                RavenVideoCard(
                    item = mediaItem,
                    onClick = onClick,
                    modifier = Modifier.fillMaxWidth(),
                    onLongClick = onLongClick,
                    subtitleOverride = "$siteLabel · ${fav.kind.displayLabel()} · ${formatRelativeTime(fav.addedAt)}",
                )
            } else {
                RavenGalleryCard(
                    item = mediaItem,
                    onClick = onClick,
                    modifier = Modifier.fillMaxWidth(),
                    onLongClick = onLongClick,
                )
            }
            if (selectionMode) {
                SelectCheckBadge(
                    selected = selected,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp),
                )
            }
        }
        if (!selectionMode) FavoriteWaterfallActions(fav, onAddToShelf, onRemove)
    }
}

@Composable
private fun FavoriteWaterfallActions(
    fav: FavoriteItem,
    onAddToShelf: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenIconButton(
            onClick = onAddToShelf,
            modifier = Modifier
                .size(48.dp)
                .testTag("favorites_waterfall_shelf_${fav.compositeKey}"),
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
            modifier = Modifier
                .size(48.dp)
                .testTag("favorites_waterfall_delete_${fav.compositeKey}"),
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

@Composable
internal fun FavoriteShortWaterfallCard(
    fav: FavoriteItem,
    siteLabel: String,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .testTag("favorites_waterfall_card_${fav.compositeKey}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
        FavoriteShortLabel(fav, siteLabel, Modifier.weight(1f))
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

@Composable
private fun FavoriteShortLabel(
    fav: FavoriteItem,
    siteLabel: String,
    modifier: Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = fav.title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.inkPrimary,
            maxLines = 2,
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
}
