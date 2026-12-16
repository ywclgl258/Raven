package com.raven.app.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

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
    onOpenStorageHealth: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    if (uiState.allCount == 0 && uiState.activeExtraFilterCount == 0 && !searchExpanded &&
        uiState.searchQuery.isEmpty() && !uiState.filtersExpanded && uiState.availableGroups.isEmpty() &&
        !uiState.isLowStorage
    ) return
    val baseSummary = "已完成 ${uiState.completedCount} 项 · 已用 ${RavenFormatters.formatByteSize(uiState.totalCompletedBytes)}"
    val summaryText = uiState.availableStorageBytes?.let { avail ->
        "$baseSummary · 剩余 ${RavenFormatters.formatByteSize(avail)}"
    } ?: baseSummary

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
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
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                },
                trailingActions = { DownloadsPresentationButtons(uiState, onToggleFilters, onOpenLayoutSheet) },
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
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkSecondary,
                    modifier = Modifier.weight(1f),
                )
                DownloadsPresentationButtons(uiState, onToggleFilters, onOpenLayoutSheet)
            }
        }
        if (uiState.isLowStorage) {
            DownloadsLowStorageWarningPill(
                availableStorageBytes = uiState.availableStorageBytes,
                hasStorageError = uiState.hasStorageError,
                horizontalPadding = horizontalPadding,
                onOpenStorageHealth = onOpenStorageHealth,
            )
        }
    }
}

@Composable
private fun DownloadsLowStorageWarningPill(
    availableStorageBytes: Long?,
    hasStorageError: Boolean,
    horizontalPadding: Dp,
    onOpenStorageHealth: () -> Unit,
) {
    val label = when {
        hasStorageError && availableStorageBytes != null ->
            "存储空间不足（剩余 ${RavenFormatters.formatByteSize(availableStorageBytes)}），点此清理缓存或更换目录"
        hasStorageError -> "下载因存储空间不足失败，点此检查存储健康"
        availableStorageBytes != null ->
            "当前存储剩余 ${RavenFormatters.formatByteSize(availableStorageBytes)}，点此管理存储空间"
        else -> "存储空间紧张，点此检查存储健康"
    }
    Box(
        modifier = Modifier
            .padding(horizontal = horizontalPadding)
            .heightIn(min = 48.dp)
            .clip(RavenShapes.PillShape)
            .clickable(role = Role.Button, onClick = onOpenStorageHealth)
            .testTag("downloads_low_storage_pill"),
        contentAlignment = Alignment.CenterStart,
    ) {
        RavenStatusPill(
            text = label,
            tone = RavenStatusTone.WARNING,
        )
    }
}
