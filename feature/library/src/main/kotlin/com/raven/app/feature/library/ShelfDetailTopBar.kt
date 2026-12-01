package com.raven.app.feature.library

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun BoxScope.ShelfDetailTopBar(
    uiState: ShelfDetailUiState,
    navigator: LibraryNavigator,
    onSearchQueryChange: (String) -> Unit,
    effectiveSearchExpanded: Boolean,
    scrollFraction: Float,
    topBarFrostedFraction: Float,
    topBarHeightPx: MutableIntState,
    controls: ShelfDetailControls,
) {
    val colors = LocalRavenColors.current
    RavenExpandableSearchTopBar(
        title = uiState.title.ifBlank { if (uiState.isSmartShelf) "智能片单" else "片单详情" },
        subtitle = "${uiState.visibleEntries.size} / ${uiState.totalItemCount} 项 · ${uiState.filterState.viewSort.label}",
        searchQuery = uiState.filterState.searchQuery,
        onSearchQueryChange = onSearchQueryChange,
        searchExpanded = effectiveSearchExpanded,
        onSearchExpandedChange = { controls.searchExpanded = it },
        searchPlaceholder = "片单内搜索标题或站点…",
        frostedFraction = topBarFrostedFraction,
        showBottomHairline = topBarFrostedFraction > 0.05f,
        collapseFraction = scrollFraction,
        ambientTint = colors.crimson,
        ambientGlowAlpha = 0.08f,
        navigationIcon = {
            IconButton(onClick = navigator::navigateBack) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = "返回",
                    tint = colors.inkPrimary,
                )
            }
        },
        actions = {
            IconButton(
                onClick = { controls.showOfflinePrepSheet = true },
                modifier = Modifier.testTag("shelf_offline_prep_button"),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.CloudDownload,
                    contentDescription = "离线准备",
                    tint = colors.inkPrimary,
                )
            }
            IconButton(
                onClick = { controls.showSortSheet = true },
                modifier = Modifier.testTag("shelf_sort_button"),
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.Sort,
                    contentDescription = "视图排序",
                    tint = colors.inkPrimary,
                )
            }
            IconButton(
                onClick = { controls.showEditSheet = true },
                modifier = Modifier.testTag("shelf_edit_button"),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Edit,
                    contentDescription = "编辑片单",
                    tint = colors.inkPrimary,
                )
            }
        },
        searchButtonTestTag = "shelf_search_button",
        modifier = Modifier
            .align(Alignment.TopCenter)
            .onSizeChanged { topBarHeightPx.intValue = it.height },
    )
}
