package com.raven.app.feature.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun DownloadsTagAndGroupFilters(
    uiState: DownloadsUiState,
    viewModel: DownloadsViewModel,
    horizontalPadding: Dp,
) {
    val colors = LocalRavenColors.current
    if (uiState.availableGroups.isNotEmpty()) {
        val groupOptions: List<String?> = remember(uiState.availableGroups) {
            listOf(null) + uiState.availableGroups
        }
        RavenFilterChipRow(
            items = groupOptions,
            selectedItem = uiState.groupFilter,
            labelProvider = { it ?: "全部分组" },
            onItemSelected = viewModel::selectGroupFilter,
            keyProvider = { it ?: "_all_groups" },
            contentPadding = PaddingValues(horizontal = horizontalPadding),
        )
    } else {
        Text(
            text = "可从单项菜单设置分组，或在管理中批量创建。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkTertiary,
            modifier = Modifier.padding(horizontal = horizontalPadding),
        )
    }
    DownloadsTagPanel(
        availableTagCount = uiState.availableTags.size,
        visibleTags = uiState.visibleTags,
        namespaces = uiState.tagNamespaces,
        selectedNamespace = uiState.selectedTagNamespace,
        selectedTagKeys = uiState.selectedTagKeys,
        selectedTags = uiState.availableTags.filter { it.key in uiState.selectedTagKeys },
        matchAll = uiState.tagMatchAll,
        onToggleTag = viewModel::toggleTag,
        onSelectNamespace = viewModel::selectTagNamespace,
        onToggleMatchAll = viewModel::toggleTagMatchAll,
        onClearTags = viewModel::clearTagFilters,
        horizontalPadding = horizontalPadding,
    )
}

@Composable
internal fun DownloadsResetFilters(
    uiState: DownloadsUiState,
    viewModel: DownloadsViewModel,
    horizontalPadding: Dp,
) {
    if (uiState.activeExtraFilterCount > 0 || uiState.searchQuery.isNotBlank()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.End,
        ) {
            RavenTextButton(
                text = "清除筛选",
                onClick = viewModel::resetExtraFilters,
                size = RavenButtonSize.Small,
            )
        }
    }
}

@Composable
internal fun DownloadsExtraFiltersPanel(
    uiState: DownloadsUiState,
    viewModel: DownloadsViewModel,
    onOpenGroupManager: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    AnimatedVisibility(
        visible = uiState.filtersExpanded,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            expandVertically(
                tween(RavenMotion.TAB_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
            ) + fadeIn(
                tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
            )
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            shrinkVertically(
                tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
            ) + fadeOut(
                tween(RavenMotion.MICRO_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
            )
        },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.testTag("downloads_extra_filters"),
        ) {
            RavenFilterChipRow(
                items = DownloadKindFilter.entries,
                selectedItem = uiState.kindFilter,
                labelProvider = { it.label },
                onItemSelected = viewModel::selectKindFilter,
                keyProvider = { it.name },
                contentPadding = PaddingValues(horizontal = horizontalPadding),
            )
            LibrarySiteFilterChips(
                options = uiState.siteOptions,
                selectedSiteId = uiState.siteFilter,
                onSelectSite = viewModel::selectSiteFilter,
                contentPadding = PaddingValues(horizontal = horizontalPadding),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "自定义分组",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary,
                )
                Spacer(modifier = Modifier.weight(1f))
                RavenTextButton(
                    text = "管理 ${uiState.availableGroups.size}",
                    onClick = onOpenGroupManager,
                    modifier = Modifier.testTag("downloads_open_group_manager"),
                    size = RavenButtonSize.Small,
                    maxLines = 2,
                )
            }
            DownloadsTagAndGroupFilters(uiState, viewModel, horizontalPadding)
            DownloadsResetFilters(uiState, viewModel, horizontalPadding)
        }
    }
}

@Composable
internal fun DownloadsEmptyState(
    uiState: DownloadsUiState,
    onSearch: () -> Unit,
    onResetFilters: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("downloads_empty_state"),
    ) {
        val noDownloadsAtAll = uiState.allItems.isEmpty()
        RavenEmptyState(
            title = if (noDownloadsAtAll) "还没有下载任务" else "当前分类下暂无下载项",
            message = if (noDownloadsAtAll) {
                "在视频详情页、漫画详情页或片单「离线准备」中可以将作品缓存到本地离线观看。"
            } else {
                "切换上方状态标签或清除筛选条件即可查看其他下载任务。"
            },
            icon = RavenIcons.Outlined.Download,
            actionLabel = if (noDownloadsAtAll) "去搜索作品" else "清除筛选",
            onActionClick = if (noDownloadsAtAll) onSearch else onResetFilters,
        )
    }
}
