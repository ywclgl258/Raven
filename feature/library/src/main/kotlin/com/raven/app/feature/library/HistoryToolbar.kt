package com.raven.app.feature.library

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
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
import androidx.compose.foundation.layout.BoxScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun BoxScope.HistoryToolbar(
    colors: RavenExtendedColors,
    navigator: LibraryNavigator,
    actions: HistoryScreenActions,
    uiState: HistoryUiState,
    effectiveSearchExpanded: Boolean,
    topBarFrostedFraction: Float,
    scrollFraction: Float,
    onExpand: (Boolean) -> Unit,
    onMeasure: (Int) -> Unit,
    onClear: () -> Unit,
) {
    RavenExpandableSearchTopBar(
        state = RavenSearchTopBarState(
            title = "观看与阅读历史",
            subtitle = uiState.totalCount.takeIf { it > 0 }?.let { "${uiState.entries.size} / $it 条" },
            searchQuery = uiState.searchQuery,
            onSearchQueryChange = actions.filters.updateSearchQuery,
            searchExpanded = effectiveSearchExpanded,
            onSearchExpandedChange = onExpand,
            searchPlaceholder = "搜索历史记录标题或站点…",
            searchButtonTestTag = "history_search_button",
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
                if (uiState.totalCount > 0 || uiState.selectionMode) RavenIconButton(
                    onClick = actions.selection.toggleSelectionMode,
                    modifier = Modifier.testTag("history_multiselect_button"),
                    contentDescription = "批量管理",
                ) {
                    Icon(
                        imageVector = if (uiState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                        contentDescription = null,
                        tint = if (uiState.selectionMode) colors.crimson else colors.inkPrimary,
                    )
                }
                if (uiState.totalCount > 0) {
                    RavenIconButton(
                        onClick = onClear,
                        modifier = Modifier.testTag("history_clear_button"),
                        contentDescription = "清空历史",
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
            .onSizeChanged { onMeasure(it.height) },
    )
}
