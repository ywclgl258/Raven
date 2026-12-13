package com.raven.app.feature.library

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun FavoritesGroupingBar(
    uiState: FavoritesUiState,
    actions: FavoritesScreenActions,
    showInlineSearch: Boolean,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    horizontalPadding: Dp,
) {
    if (uiState.totalCount == 0 && uiState.searchQuery.isEmpty() && !searchExpanded &&
        uiState.folders.isEmpty() && uiState.groupMode == FavoriteGroupMode.NONE && uiState.siteFilter == null &&
        uiState.kindFilter == FavoriteKindFilter.ALL
    ) return
    val chips: @Composable (PaddingValues, Modifier) -> Unit = { padding, modifier ->
        RavenFilterChipRow(
            items = FavoriteGroupMode.entries,
            selectedItem = uiState.groupMode,
            labelProvider = { it.label },
            onItemSelected = actions.filters.selectGroupMode,
            keyProvider = { it.name },
            iconProvider = { mode -> mode.icon() },
            contentPadding = padding,
            modifier = modifier,
        )
    }
    if (showInlineSearch) {
        LibraryExpandableInlineSearchRow(
            query = uiState.searchQuery,
            onQueryChange = actions.filters.updateSearchQuery,
            expanded = searchExpanded,
            onExpandedChange = onSearchExpandedChange,
            placeholder = "搜索收藏的作品、标签或作者…",
            searchButtonTestTag = "favorites_search_button",
            modifier = Modifier.padding(horizontal = horizontalPadding),
            leadingContent = { chips(PaddingValues(horizontal = 0.dp), Modifier.weight(1f)) },
        )
    } else {
        chips(PaddingValues(horizontal = horizontalPadding), Modifier)
    }
}

private fun FavoriteGroupMode.icon() = when (this) {
    FavoriteGroupMode.FOLDER -> RavenIcons.Outlined.Folder
    FavoriteGroupMode.TAG -> RavenIcons.Outlined.Translate
    FavoriteGroupMode.AUTHOR -> RavenIcons.Outlined.Person
    FavoriteGroupMode.SITE -> RavenIcons.Outlined.Public
    FavoriteGroupMode.KIND -> RavenIcons.Outlined.Category
    FavoriteGroupMode.NONE -> null
}
