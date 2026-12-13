package com.raven.app.feature.library

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSearchTopBarState
import com.raven.app.core.designsystem.component.RavenSearchTopBarStyle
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
        state = RavenSearchTopBarState(
            title = uiState.title.ifBlank { if (uiState.isSmartShelf) "智能片单" else "片单详情" },
            subtitle = uiState.totalItemCount.takeIf { it > 0 }?.let { "${uiState.visibleEntries.size} / $it 项 · ${uiState.filterState.viewSort.label}" },
            searchQuery = uiState.filterState.searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            searchExpanded = effectiveSearchExpanded,
            onSearchExpandedChange = { controls.searchExpanded = it },
            searchPlaceholder = "片单内搜索标题或站点…",
            searchButtonTestTag = "shelf_search_button",
        ),
        style = RavenSearchTopBarStyle(
            frostedFraction = topBarFrostedFraction,
            showBottomHairline = topBarFrostedFraction > 0.05f,
            collapseFraction = scrollFraction,
            ambientTint = colors.crimson,
            ambientGlowAlpha = 0.08f,
            navigationIcon = {
                RavenBackAction(onClick = navigator::navigateBack)
            },
            actions = {
                if (uiState.totalItemCount > 0) {
                    RavenIconButton(
                        onClick = { controls.showOfflinePrepSheet = true },
                        modifier = Modifier.testTag("shelf_offline_prep_button"),
                        contentDescription = "离线准备",
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.CloudDownload,
                            contentDescription = null,
                            tint = colors.inkPrimary,
                        )
                    }
                    RavenIconButton(
                        onClick = { controls.showSortSheet = true },
                        modifier = Modifier.testTag("shelf_sort_button"),
                        contentDescription = "视图排序",
                    ) {
                        Icon(
                            imageVector = RavenIcons.AutoMirrored.Sort,
                            contentDescription = null,
                            tint = colors.inkPrimary,
                        )
                    }
                }
                RavenIconButton(
                    onClick = { controls.showEditSheet = true },
                    modifier = Modifier.testTag("shelf_edit_button"),
                    contentDescription = "编辑片单",
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.Edit,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                    )
                }
            },
        ),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .onSizeChanged { topBarHeightPx.intValue = it.height },
    )
}
