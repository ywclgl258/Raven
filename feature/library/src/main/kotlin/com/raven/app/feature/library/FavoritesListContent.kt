package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactMediaRow
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.model.FavoriteItem

@Composable
internal fun FavoritesListContent(
    uiState: FavoritesUiState,
    actions: FavoritesScreenActions,
    onFavoriteClick: (FavoriteItem) -> Unit,
    listState: LazyListState,
    contentTopPadding: Dp,
    showInlineSearch: Boolean,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onAddToShelf: (FavoriteItem) -> Unit,
    onOrganize: (FavoriteItem) -> Unit = {},
    onOpenSearch: () -> Unit = {},
) {
    val orderedKeys = remember(uiState.items) { uiState.items.map { it.compositeKey } }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .libraryListDragSelect(listState = listState, orderedKeys = orderedKeys, onSelectKeys = actions.selection.selectRange),
            contentPadding = PaddingValues(top = contentTopPadding, bottom = if (uiState.selectionMode) librarySelectionBottomPadding() else 104.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "fav_grouping_bar") {
                FavoritesGroupingBar(uiState, actions, showInlineSearch, searchExpanded, onSearchExpandedChange, 16.dp)
            }
            if (uiState.items.isEmpty()) {
                item(key = "fav_empty") {
                    FavoritesEmptyState(
                        uiState = uiState,
                        onSearch = onOpenSearch,
                        onResetFilters = actions.filters.resetFilters,
                    )
                }
            } else {
                uiState.sections.forEach { section ->
                    item(key = "hdr_${section.key}") {
                        FavoritesSectionHeader(section, uiState, actions, Modifier.padding(horizontal = 16.dp))
                    }
                    if (!section.isCollapsed) {
                        section.items.forEach { fav ->
                            item(key = favoriteItemKey(section, fav, uiState.groupMode)) {
                                FavoriteListItem(fav, section, uiState, onFavoriteClick, actions.selection.toggleSelectItem, onAddToShelf, actions.item.removeFavorite, onOrganize)
                            }
                        }
                    }
                }
            }
        }
        if (!uiState.selectionMode) {
            RavenScrollToTopButton(
                listState = listState,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 96.dp),
            )
        }
    }
}

@Composable
private fun LazyItemScope.FavoriteListItem(
    fav: FavoriteItem,
    section: FavoriteSection,
    uiState: FavoritesUiState,
    onClick: (FavoriteItem) -> Unit,
    onLongClick: (FavoriteItem) -> Unit,
    onAddToShelf: (FavoriteItem) -> Unit,
    onRemove: (FavoriteItem) -> Unit,
    onOrganize: (FavoriteItem) -> Unit = {},
) {
    val selected = fav.compositeKey in uiState.selectedKeys
    val siteLabel = uiState.siteLabels[fav.siteId] ?: fav.siteId.value
    val mediaItem = fav.toMediaItemOrNull()

    if (mediaItem != null) {
        RavenCompactMediaRow(
            item = mediaItem,
            onClick = { onClick(fav) },
            onLongClick = { onLongClick(fav) },
            subtitle = "$siteLabel · ${fav.kind.displayLabel()}",
            readoutText = formatRelativeTime(fav.addedAt),
            trailingContent = {
                FavoriteMediaRowTrailing(
                    selectionMode = uiState.selectionMode,
                    selected = selected,
                    onAddToShelf = { onAddToShelf(fav) },
                    onRemove = { onRemove(fav) },
                    onOrganize = { onOrganize(fav) },
                )
            },
            modifier = libraryItemMotion().padding(horizontal = 16.dp),
        )
    } else {
        FavoriteTagRow(
            fav = fav,
            siteLabel = siteLabel,
            selectionMode = uiState.selectionMode,
            selected = selected,
            onClick = { onClick(fav) },
            onRemove = { onRemove(fav) },
        )
    }
}

// animateItem is scoped to a lazy item.
@Suppress("ModifierFactoryExtensionFunction")
@Composable
internal fun LazyItemScope.libraryItemMotion(): Modifier =
    if (LocalMotionReduced.current) Modifier else Modifier.animateItem(fadeInSpec = null)
