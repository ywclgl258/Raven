package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.computeScrollChromeFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.ImageFavorite

internal fun LazyGridScope.imageAlbumHeaders(
    uiState: ImageFavoritesUiState,
    sections: Map<String, List<ImageFavorite>>,
    actions: ImageFavoritesScreenActions,
    onPlay: () -> Unit,
    onFilterTags: () -> Unit,
    onClear: (() -> Unit)?,
    selection: ImageFavoritesSelection,
) {
    uiState.message?.let { message ->
        item(key = "message", span = { GridItemSpan(maxLineSpan) }) {
            LibraryFeedbackBanner(message, tone = RavenStatusTone.ACCENT, onDismiss = actions.items.clearMessage)
        }
    }
    if (uiState.totalCount == 0 && uiState.searchQuery.isBlank() && uiState.siteFilter == null && onClear == null) return
    item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RavenSearchField(
                query = uiState.searchQuery,
                onQueryChange = actions.filters.updateSearchQuery,
                placeholder = "按作品标题或站点筛选单图…",
                modifier = Modifier.weight(1f),
            )
            onClear?.let { ImageFavoritesClearButton(it, enabled = selection.exportProgress == null) }
        }
    }
    if (uiState.siteOptions.isNotEmpty()) {
        item(key = "sites", span = { GridItemSpan(maxLineSpan) }) {
            LibrarySiteFilterChips(
                uiState.siteOptions,
                uiState.siteFilter,
                actions.filters.selectSiteFilter,
                contentPadding = PaddingValues(0.dp),
            )
        }
    }
    if (uiState.totalCount > 0) {
        item(key = "album_controls", span = { GridItemSpan(maxLineSpan) }) {
            ImageFavoritesAlbumControls(uiState, actions, onPlay, onFilterTags)
        }
    }
    if (sections.isEmpty()) {
        item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
            RavenEmptyState(
                title = if (uiState.totalCount == 0) "暂无单图收藏" else "没有匹配的单图",
                message = if (uiState.totalCount == 0) "在漫画或写真阅读器中收藏喜欢的单页图片。"
                else "尝试清除关键词、站点或标签筛选。",
                icon = RavenIcons.Outlined.Collections,
            )
        }
    }
}

internal fun LazyGridScope.imageAlbumEntries(
    uiState: ImageFavoritesUiState,
    sections: Map<String, List<ImageFavorite>>,
    actions: ImageFavoritesScreenActions,
    onPreview: (ImageFavorite) -> Unit,
    selection: ImageFavoritesSelection,
) {
    sections.forEach { (key, favorites) ->
        item(key = "section:$key", span = { GridItemSpan(maxLineSpan) }) {
            val first = favorites.first()
            val siteLabel = uiState.siteLabels[first.siteId] ?: first.siteId.value
            ImageFavoritesSectionHeading(first, siteLabel, uiState.grouping, favorites.size)
        }
        items(favorites, key = { "favorite:${it.id}" }) { favorite ->
            ImageFavoriteCard(
                favorite = favorite,
                siteLabel = uiState.siteLabels[favorite.siteId] ?: favorite.siteId.value,
                selection = selection,
                onOpen = { onPreview(favorite) },
                onSelect = { actions.selection.toggleSelection(favorite.id) },
            )
        }
    }
}

@Composable
internal fun ImageFavoritesGrid(
    uiState: ImageFavoritesUiState,
    sections: Map<String, List<ImageFavorite>>,
    actions: ImageFavoritesScreenActions,
    onPreview: (ImageFavorite) -> Unit,
    onPlay: () -> Unit,
    onFilterTags: () -> Unit,
    onClear: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onScrollFractionChange: ((Float) -> Unit)? = null,
) {
    val selection = uiState.selection
    val gridState = rememberLazyGridState()
    LibraryReselectScrollEffect(gridState, enabled = onScrollFractionChange != null)
    val thresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
    LaunchedEffect(gridState, thresholdPx, onScrollFractionChange) {
        if (onScrollFractionChange == null) return@LaunchedEffect
        snapshotFlow {
            computeScrollChromeFraction(
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                thresholdPx = thresholdPx,
            )
        }.collect { onScrollFractionChange(it) }
    }
    val orderedIds = remember(sections) { sections.values.flatten().map(ImageFavorite::id) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(computeLibraryGridColumns(maxWidth.value.toInt())),
            modifier = Modifier
                .fillMaxSize()
                .libraryGridDragSelect(
                    gridState = gridState,
                    orderedKeys = orderedIds,
                    keyResolver = { key ->
                        val str = key as? String ?: return@libraryGridDragSelect null
                        if (str.startsWith("favorite:")) str.removePrefix("favorite:") else null
                    },
                    enabled = selection.exportProgress == null,
                    onSelectKeys = actions.selection.selectRange,
                ),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 10.dp,
                end = 16.dp,
                bottom = if (selection.active) 96.dp else 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            imageAlbumHeaders(
                uiState, sections, actions, onPlay, onFilterTags, onClear, selection,
            )
            imageAlbumEntries(uiState, sections, actions, onPreview, selection)
        }
    }
}
