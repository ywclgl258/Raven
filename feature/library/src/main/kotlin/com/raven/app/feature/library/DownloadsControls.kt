package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    RavenIconButton(
        onClick = onToggleFilters,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(
                if (uiState.filtersExpanded || uiState.activeExtraFilterCount > 0) {
                    colors.crimson.copy(alpha = 0.16f)
                } else {
                    colors.surface2
                },
            )
            .border(0.5.dp, colors.hairline, CircleShape)
            .testTag("downloads_filter_toggle_button"),
        contentDescription = "筛选，已启用 ${uiState.activeExtraFilterCount} 项",
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.FilterList,
            contentDescription = null,
            tint = if (uiState.activeExtraFilterCount > 0) colors.crimson else colors.inkPrimary,
        )
    }
    RavenIconButton(
        onClick = onOpenLayoutSheet,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.hairline, CircleShape)
            .testTag("downloads_layout_button"),
        contentDescription = "排列与分组",
    ) {
        Icon(
            imageVector = RavenIcons.AutoMirrored.Sort,
            contentDescription = null,
            tint = if (uiState.sort != DownloadSort.RECENT || uiState.groupMode != DownloadGroupMode.NONE) {
                colors.crimson
            } else {
                colors.inkPrimary
            },
        )
    }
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
