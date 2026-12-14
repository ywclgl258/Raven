package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle
import com.raven.app.core.designsystem.theme.RavenTabularSmallTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.ImageFavorite

@Composable
internal fun ImageFavoritesAlbumControls(
    uiState: ImageFavoritesUiState,
    actions: ImageFavoritesScreenActions,
    onPlay: () -> Unit,
    onFilterTags: () -> Unit,
) {
    LibraryFilterRow(actions = {
        if (!uiState.selection.active) {
            RavenIconButton(
                icon = RavenIcons.Outlined.PlayArrow,
                contentDescription = "幻灯片",
                onClick = onPlay,
                enabled = uiState.items.isNotEmpty(),
            )
            RavenIconButton(
                icon = RavenIcons.Outlined.CheckBox,
                contentDescription = "多选",
                onClick = actions.selection.enterSelection,
                enabled = uiState.items.isNotEmpty(),
            )
        }
    }) {
        LibraryFilterPicker(
            title = stringResource(R.string.library_filter_grouping),
            options = ImageFavoritesGrouping.entries,
            current = uiState.grouping,
            label = ImageFavoritesGrouping::label,
            onSelect = actions.filters.selectGrouping,
        )
        LibrarySiteFilter(uiState.siteOptions, uiState.siteFilter, actions.filters.selectSiteFilter)
        if (uiState.tagOptions.isNotEmpty() || uiState.selectedTag != null) {
            RavenFilterChip(
                label = uiState.selectedTag?.label ?: stringResource(R.string.library_filter_tag),
                selected = uiState.selectedTag != null,
                onClick = onFilterTags,
                trailingIcon = RavenIcons.Outlined.ExpandMore,
            )
        }
    }
}

@Composable
internal fun ImageFavoritesSectionHeading(
    first: ImageFavorite,
    siteLabel: String,
    grouping: ImageFavoritesGrouping,
    count: Int,
) {
    val colors = LocalRavenColors.current
    val bySite = grouping == ImageFavoritesGrouping.SITE
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = if (bySite) siteLabel else first.mediaTitle.ifBlank { first.mediaId },
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
        )
        Text(
            text = if (bySite) "$count 张" else "$siteLabel · $count 张",
            style = RavenTabularMediumTextStyle,
            color = colors.inkSecondary,
        )
    }
}

@Composable
internal fun ImageFavoriteCard(
    favorite: ImageFavorite,
    siteLabel: String,
    selection: ImageFavoritesSelection,
    onOpen: () -> Unit,
    onSelect: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val selected = favorite.id in selection.ids
    val displayPage = favorite.pageIndex.coerceAtLeast(1)
    val interaction = if (selection.active) {
        Modifier.toggleable(selected, enabled = selection.exportProgress == null, role = Role.Checkbox) { onSelect() }
    } else {
        Modifier.combinedClickable(role = Role.Button, onClick = onOpen, onLongClick = onSelect, onLongClickLabel = "选择图片")
    }
    Column(
        modifier = Modifier
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(if (selected) 2.dp else 0.5.dp, if (selected) colors.crimson else colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .then(interaction)
            .testTag("image_favorite_card_${favorite.id}"),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.74f).background(colors.surface2)) {
            RavenImage(
                url = favorite.imageUrl.ifBlank { favorite.pageUrl },
                siteId = favorite.siteId,
                contentDescription = "第 $displayPage 页",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .clip(RavenShapes.BadgeShape).background(colors.badgeBackdrop)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text("P$displayPage", style = RavenTabularSmallTextStyle, color = colors.inkPrimary)
            }
            if (selected) {
                Icon(
                    imageVector = RavenIcons.Outlined.Check,
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .clip(RavenShapes.BadgeShape).background(colors.badgeBackdrop).padding(4.dp),
                    tint = colors.crimson,
                )
            }
        }
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = favorite.mediaTitle.ifBlank { favorite.mediaId },
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(siteLabel, style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary, maxLines = 1)
        }
    }
}
