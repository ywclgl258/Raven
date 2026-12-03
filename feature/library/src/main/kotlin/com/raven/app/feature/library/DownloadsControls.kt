package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun DownloadsPresentationButtons(
    uiState: DownloadsUiState,
    onToggleFilters: () -> Unit,
    onOpenLayoutSheet: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val hasFilters = uiState.activeExtraFilterCount > 0
    val customPresentation = uiState.sort != DownloadSort.RECENT || uiState.groupMode != DownloadGroupMode.NONE
    RavenIconButton(
        icon = RavenIcons.Outlined.FilterList,
        contentDescription = "筛选，已启用 ${uiState.activeExtraFilterCount} 项",
        onClick = onToggleFilters,
        modifier = Modifier.testTag("downloads_filter_toggle_button"),
        containerColor = if (hasFilters || uiState.filtersExpanded) colors.crimson.copy(alpha = 0.16f) else colors.surface2,
        tint = if (hasFilters) colors.crimson else colors.inkPrimary,
    )
    RavenIconButton(
        icon = RavenIcons.AutoMirrored.Sort,
        contentDescription = "排列与分组",
        onClick = onOpenLayoutSheet,
        modifier = Modifier.testTag("downloads_layout_button"),
        containerColor = colors.surface2,
        tint = if (customPresentation) colors.crimson else colors.inkPrimary,
    )
}

/** 下载页筛选与批量控制层：搜索/展示行、状态标签、批量控制、高级筛选面板与空状态。 */
@Composable
internal fun DownloadsSearchAndPresentationRow(
    uiState: DownloadsUiState,
    onQueryChange: (String) -> Unit,
    onToggleFilters: () -> Unit,
    onOpenLayoutSheet: () -> Unit,
    horizontalPadding: Dp = 16.dp,
    showInlineSearch: Boolean = true,
    searchExpanded: Boolean = false,
    onSearchExpandedChange: (Boolean) -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val summaryText = "已完成 ${uiState.completedCount} 项 · ${RavenFormatters.formatByteSize(uiState.totalCompletedBytes)}"

    val filterAndSortButtons: @Composable () -> Unit = {
        DownloadsPresentationButtons(uiState, onToggleFilters, onOpenLayoutSheet)
    }

    if (showInlineSearch) {
        LibraryExpandableInlineSearchRow(
            query = uiState.searchQuery,
            onQueryChange = onQueryChange,
            expanded = searchExpanded,
            onExpandedChange = onSearchExpandedChange,
            placeholder = "搜索标题、标签、站点或分组…",
            searchButtonTestTag = "downloads_search_button",
            searchButtonContainer = true,
            modifier = Modifier.padding(horizontal = horizontalPadding),
            leadingContent = {
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            },
            trailingActions = { filterAndSortButtons() },
        )
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            filterAndSortButtons()
        }
    }
}
