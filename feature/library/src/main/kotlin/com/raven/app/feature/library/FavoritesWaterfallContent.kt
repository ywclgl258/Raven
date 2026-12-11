package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.FavoriteItem

@Composable
internal fun FavoritesWaterfallContent(
    uiState: FavoritesUiState,
    actions: FavoritesScreenActions,
    onFavoriteClick: (FavoriteItem) -> Unit,
    gridState: LazyStaggeredGridState,
    contentTopPadding: Dp,
    showInlineSearch: Boolean,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onAddToShelf: (FavoriteItem) -> Unit,
    onOrganize: (FavoriteItem) -> Unit = {},
) {
    val orderedKeys = remember(uiState.items) { uiState.items.map { it.compositeKey } }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = computeCollectionWaterfallColumns(maxWidth.value.toInt())
        LazyVerticalStaggeredGrid(
            state = gridState,
            columns = StaggeredGridCells.Fixed(columns),
            modifier = Modifier
                .fillMaxSize()
                .libraryStaggeredDragSelect(gridState, orderedKeys, onSelectKeys = actions.selection.selectRange)
                .testTag("favorites_waterfall_grid"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = contentTopPadding,
                bottom = if (uiState.selectionMode) 96.dp else 24.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 10.dp,
        ) {
            item(key = "fav_grouping_bar", span = StaggeredGridItemSpan.FullLine) {
                FavoritesGroupingBar(uiState, actions, showInlineSearch, searchExpanded, onSearchExpandedChange, 0.dp)
            }

            if (uiState.items.isEmpty()) {
                item(key = "fav_empty", span = StaggeredGridItemSpan.FullLine) {
                    FavoritesEmptyState(uiState)
                }
            } else {
                uiState.sections.forEach { section ->
                    item(key = "hdr_${section.key}", span = StaggeredGridItemSpan.FullLine) {
                        FavoritesSectionHeader(section, uiState, actions)
                    }
                    if (!section.isCollapsed) {
                        staggeredItems(
                            items = section.items,
                            key = { favoriteItemKey(section, it, uiState.groupMode) },
                        ) { fav ->
                            FavoriteWaterfallItem(fav, uiState, onFavoriteClick, actions.selection.toggleSelectItem, onAddToShelf, actions.item.removeFavorite)
                        }
                    }
                }
            }
        }
        if (!uiState.selectionMode) {
            RavenScrollToTopButton(
                staggeredGridState = gridState,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 22.dp),
            )
        }
    }
}

@Composable
private fun FavoriteWaterfallItem(
    fav: FavoriteItem,
    uiState: FavoritesUiState,
    onClick: (FavoriteItem) -> Unit,
    onLongClick: (FavoriteItem) -> Unit,
    onAddToShelf: (FavoriteItem) -> Unit,
    onRemove: (FavoriteItem) -> Unit,
) {
    val selected = fav.compositeKey in uiState.selectedKeys
    val siteLabel = uiState.siteLabels[fav.siteId] ?: fav.siteId.value
    val mediaItem = fav.toMediaItemOrNull()

    if (mediaItem != null) {
        FavoriteMediaWaterfallCard(
            fav = fav,
            mediaItem = mediaItem,
            siteLabel = siteLabel,
            selectionMode = uiState.selectionMode,
            selected = selected,
            onClick = { onClick(fav) },
            onLongClick = { onLongClick(fav) },
            onAddToShelf = { onAddToShelf(fav) },
            onRemove = { onRemove(fav) },
        )
    } else {
        FavoriteShortWaterfallCard(
            fav = fav,
            siteLabel = siteLabel,
            selectionMode = uiState.selectionMode,
            selected = selected,
            onClick = { onClick(fav) },
            onRemove = { onRemove(fav) },
        )
    }
}

@Composable
internal fun FavoritesEmptyState(uiState: FavoritesUiState) {
    RavenEmptyState(
        title = if (uiState.totalCount == 0) "暂无收藏内容" else "没有匹配的收藏",
        message = if (uiState.totalCount == 0) {
            "收藏喜欢的作品后，可在这里跨站检索、按文件夹/标签/作者整理，并批量移入片单。"
        } else {
            "尝试清除搜索关键词，或切换分组方式。"
        },
        icon = RavenIcons.Outlined.FavoriteBorder,
    )
}
