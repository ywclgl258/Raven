package com.raven.app.feature.library

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSearchTopBarState
import com.raven.app.core.designsystem.component.RavenSearchTopBarStyle
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.FavoriteItem

@Composable
internal fun BoxScope.FavoritesTopBar(
    uiState: FavoritesUiState,
    actions: FavoritesScreenActions,
    effectiveSearchExpanded: Boolean,
    scrollFractionProvider: () -> Float,
    activeLayout: LibraryCollectionLayout,
    onSearchExpandedChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onToggleLayout: () -> Unit,
    onClearSite: () -> Unit,
    onSizeChanged: (IntSize) -> Unit,
) {
    val colors = LocalRavenColors.current
    val topBarFrostedFractionProvider: () -> Float = remember(effectiveSearchExpanded, scrollFractionProvider) {
        { if (effectiveSearchExpanded) 1f else scrollFractionProvider() }
    }
    RavenExpandableSearchTopBar(
        state = RavenSearchTopBarState(
            title = "我的收藏",
            subtitle = "共 ${uiState.items.size} / ${uiState.totalCount} 项",
            searchQuery = uiState.searchQuery,
            onSearchQueryChange = actions.filters.updateSearchQuery,
            searchExpanded = effectiveSearchExpanded,
            onSearchExpandedChange = onSearchExpandedChange,
            searchPlaceholder = "搜索收藏的作品或站点…",
            searchButtonTestTag = "favorites_search_button",
        ),
        style = RavenSearchTopBarStyle(
            frostedFractionProvider = topBarFrostedFractionProvider,
            showBottomHairline = true,
            ambientTint = colors.crimson,
            ambientGlowAlpha = 0.08f,
            navigationIcon = {
                RavenBackAction(onClick = onBack)
            },
            actions = {
                LibraryCollectionLayoutButton(
                    layout = activeLayout,
                    onToggle = onToggleLayout,
                )
                RavenIconButton(
                    onClick = actions.selection.toggleSelectionMode,
                    modifier = Modifier.testTag("favorites_multiselect_button"),
                    contentDescription = "批量管理",
                ) {
                    Icon(
                        imageVector = if (uiState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                        contentDescription = null,
                        tint = if (uiState.selectionMode) colors.crimson else colors.inkPrimary,
                    )
                }
                if (uiState.siteFilter != null && uiState.items.isNotEmpty()) {
                    RavenIconButton(
                        onClick = onClearSite,
                        modifier = Modifier.testTag("favorites_clear_site_button"),
                        contentDescription = "清空当前站点收藏",
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.DeleteOutline,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                        )
                    }
                }
            },
        ),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .onSizeChanged(onSizeChanged),
    )
}

@Composable
internal fun BoxScope.FavoritesSelectionToolbar(
    uiState: FavoritesUiState,
    actions: FavoritesScreenActions,
    onOrganize: (List<FavoriteItem>) -> Unit,
    onAddToShelf: (List<FavoriteItem>) -> Unit,
    onRemove: () -> Unit,
) {
    val selectedItems = uiState.items.filter { it.compositeKey in uiState.selectedKeys }
    RavenFloatingToolbar(
        selectedCount = selectedItems.size,
        onClearSelection = actions.selection.clearSelection,
        actions = listOf(
            RavenToolbarAction(
                id = "select_all",
                label = "全选",
                icon = RavenIcons.Outlined.SelectAll,
                enabled = uiState.items.isNotEmpty(),
                onClick = actions.selection.selectAllVisible,
            ),
            RavenToolbarAction(
                id = "organize",
                label = "整理",
                icon = RavenIcons.Outlined.Folder,
                enabled = selectedItems.isNotEmpty(),
                onClick = { if (selectedItems.isNotEmpty()) onOrganize(selectedItems) },
            ),
            RavenToolbarAction(
                id = "add_shelf",
                label = "加入片单",
                icon = RavenIcons.Outlined.BookmarkBorder,
                enabled = selectedItems.isNotEmpty(),
                onClick = {
                    if (selectedItems.isNotEmpty()) onAddToShelf(selectedItems)
                },
            ),
            RavenToolbarAction(
                id = "remove",
                label = "移除",
                icon = RavenIcons.Outlined.DeleteOutline,
                destructive = true,
                enabled = selectedItems.isNotEmpty(),
                onClick = {
                    if (selectedItems.isNotEmpty()) onRemove()
                },
            ),
        ),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .testTag("favorites_floating_toolbar"),
    )
}
