package com.raven.app.feature.library

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import androidx.compose.foundation.layout.BoxScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun BoxScope.HistoryToolbar(
    colors: RavenExtendedColors,
    navigator: LibraryNavigator,
    viewModel: HistoryViewModel,
    uiState: HistoryUiState,
    effectiveSearchExpanded: Boolean,
    topBarFrostedFraction: Float,
    scrollFraction: Float,
    onExpand: (Boolean) -> Unit,
    onMeasure: (Int) -> Unit,
    onClear: () -> Unit,
) {
    RavenExpandableSearchTopBar(
        title = "观看与阅读历史",
        subtitle = "共 ${uiState.entries.size} / ${uiState.totalCount} 条",
        searchQuery = uiState.searchQuery,
        onSearchQueryChange = viewModel::updateSearchQuery,
        searchExpanded = effectiveSearchExpanded,
        onSearchExpandedChange = onExpand,
        searchPlaceholder = "搜索历史记录标题或站点…",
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
                onClick = { viewModel.toggleSelectionMode() },
                modifier = Modifier.testTag("history_multiselect_button"),
            ) {
                Icon(
                    imageVector = if (uiState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                    contentDescription = "批量管理",
                    tint = if (uiState.selectionMode) colors.crimson else colors.inkPrimary,
                )
            }
            if (uiState.totalCount > 0) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.testTag("history_clear_button"),
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.DeleteOutline,
                        contentDescription = "清空历史",
                        tint = colors.inkSecondary,
                    )
                }
            }
        },
        searchButtonTestTag = "history_search_button",
        modifier = Modifier
            .align(Alignment.TopCenter)
            .onSizeChanged { onMeasure(it.height) },
    )
}
