package com.raven.app.feature.library

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun FavoriteCollectionFilters(
    uiState: FavoritesUiState,
    viewModel: FavoritesViewModel,
    showInlineSearch: Boolean,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    horizontalPadding: Dp,
) {
    if (showInlineSearch) {
        LibraryExpandableInlineSearchRow(
            query = uiState.searchQuery,
            onQueryChange = viewModel::updateSearchQuery,
            expanded = searchExpanded,
            onExpandedChange = onSearchExpandedChange,
            placeholder = "搜索收藏的作品或站点…",
            searchButtonTestTag = "favorites_search_button",
            modifier = Modifier.padding(horizontal = horizontalPadding),
            leadingContent = {
                RavenFilterChipRow(
                    items = FavoriteKindFilter.entries,
                    selectedItem = uiState.kindFilter,
                    labelProvider = { it.label },
                    onItemSelected = viewModel::selectKindFilter,
                    keyProvider = { it.name },
                    contentPadding = PaddingValues(horizontal = 0.dp),
                    modifier = Modifier.weight(1f),
                )
            },
        )
    } else {
        RavenFilterChipRow(
            items = FavoriteKindFilter.entries,
            selectedItem = uiState.kindFilter,
            labelProvider = { it.label },
            onItemSelected = viewModel::selectKindFilter,
            keyProvider = { it.name },
            contentPadding = PaddingValues(horizontal = horizontalPadding),
        )
    }
}

@Composable
internal fun FavoritesEmptyState(uiState: FavoritesUiState) {
    RavenEmptyState(
        title = if (uiState.totalCount == 0) "暂无收藏内容" else "没有匹配的收藏",
        message = if (uiState.totalCount == 0) {
            "收藏喜欢的作品、标签或作者后，可在这里跨站统一检索并批量整理进片单。"
        } else {
            "尝试清除关键词或切换类型与站点筛选。"
        },
        icon = RavenIcons.Outlined.FavoriteBorder,
    )
}

@Composable
internal fun FavoritesMessage(uiState: FavoritesUiState, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    LibraryFeedbackBanner(
        message = uiState.message.orEmpty(),
        tone = RavenStatusTone.ACCENT,
        onDismiss = onDismiss,
        modifier = modifier,
    )
}
