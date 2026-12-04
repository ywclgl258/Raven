package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress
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
                subtitleOverride = "$siteLabel · ${fav.kind.displayLabel()} · ${formatRelativeTime(fav.addedAt)}",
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
    onAddToShelf: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    var menuExpanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = "更多操作" }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = "更多操作",
                ) {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    menuExpanded = true
                }
                .testTag("favorites_waterfall_more_${fav.compositeKey}"),
            contentAlignment = Alignment.TopEnd,
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 7.dp, end = 7.dp)
                    .size(30.dp)
                    .ravenSpringPress(interactionSource = interactionSource)
                    .clip(CircleShape)
                    .ravenInteractiveLight(
                        interactionSource = interactionSource,
                        shape = CircleShape,
                        glowColor = colors.interactiveGlow,
                    )
                    .background(colors.badgeBackdrop)
                    .border(0.5.dp, colors.rimHighlight, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.MoreVert,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        FavoriteCoverDropdownMenu(
            fav = fav,
            expanded = menuExpanded,
            onDismiss = { menuExpanded = false },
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
    onAddToShelf: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = LocalRavenColors.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = colors.surface2,
    ) {
        DropdownMenuItem(
            text = { Text("加入片单", color = colors.inkPrimary) },
            leadingIcon = { Icon(RavenIcons.Outlined.BookmarkAdd, contentDescription = null, tint = colors.inkPrimary) },
            onClick = {
                onDismiss()
                onAddToShelf()
            },
            modifier = Modifier.testTag("favorites_waterfall_shelf_${fav.compositeKey}"),
        )
        DropdownMenuItem(
            text = { Text("取消收藏", color = colors.error) },
            leadingIcon = { Icon(RavenIcons.Outlined.DeleteOutline, contentDescription = null, tint = colors.error) },
            onClick = {
                onDismiss()
                onRemove()
            },
            modifier = Modifier.testTag("favorites_waterfall_delete_${fav.compositeKey}"),
        )
    }
}
