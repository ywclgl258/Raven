package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import com.raven.app.core.designsystem.component.RavenTopBannerItem
import com.raven.app.core.designsystem.component.RavenTopBannerSlot
import com.raven.app.core.model.DownloadItem

internal fun downloadHeaders(
    uiState: DownloadsUiState,
    actions: DownloadsScreenActions,
    showInlineSearch: Boolean,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onOpenLayoutSheet: () -> Unit,
    onOpenGroupManager: () -> Unit,
    onCleanCompleted: () -> Unit,
    horizontalPadding: Dp,
    header: (String, @Composable () -> Unit) -> Unit,
) {
    // v3.2 §8.2: 同屏最多 1 条顶部横幅，优先级「网络策略 > 批量入队 > 离线超分」。
    val topBanners = buildList<RavenTopBannerItem> {
        val constrained = !uiState.networkPolicy.isConnected ||
            (uiState.networkPolicy.unmeteredOnly && uiState.networkPolicy.isMetered)
        if (constrained && (uiState.inProgressCount > 0 || uiState.pausedCount > 0)) {
            add(
                RavenTopBannerItem(key = "dl_net_policy", priority = 0) {
                    DownloadsNetworkPolicyBanners(uiState, horizontalPadding = horizontalPadding)
                },
            )
        }
        if (uiState.showBatchBanner) {
            add(
                RavenTopBannerItem(key = "dl_batch_banner", priority = 1) {
                    DownloadsBatchProgressBanner(
                        progress = uiState.batchProgress,
                        onCancel = actions.batch.cancelBatchEnqueue,
                        onDismiss = actions.batch.dismissBatchErrors,
                        horizontalPadding = horizontalPadding,
                    )
                },
            )
        }
        if (uiState.upscaleProgress.isRunning) {
            add(
                RavenTopBannerItem(key = "dl_upscale_banner", priority = 2) {
                    DownloadsUpscaleProgressBanner(
                        progress = uiState.upscaleProgress,
                        onCancel = actions.tools.cancelUpscale,
                        horizontalPadding = horizontalPadding,
                    )
                },
            )
        }
    }
    if (topBanners.isNotEmpty()) {
        header("dl_top_banner") {
            RavenTopBannerSlot(items = topBanners)
        }
    }

    header("dl_search_and_view") {
        DownloadsSearchAndPresentationRow(
            uiState = uiState,
            onQueryChange = actions.filters.updateSearchQuery,
            onToggleFilters = actions.filters.toggleFiltersExpanded,
            onOpenLayoutSheet = onOpenLayoutSheet,
            horizontalPadding = horizontalPadding,
            showInlineSearch = showInlineSearch,
            searchExpanded = searchExpanded,
            onSearchExpandedChange = onSearchExpandedChange,
            onOpenStorageHealth = actions.batch.openStorageHealth,
        )
    }

    header("dl_status_tabs") {
        DownloadsStatusFilterTabs(
            uiState = uiState,
            onSelectTab = actions.filters.selectTab,
            modifier = Modifier.testTag("downloads_status_tabs"),
            horizontalPadding = horizontalPadding,
        )
    }

    if (uiState.hasBatchControls()) {
        header("dl_batch_controls") {
            DownloadsBatchControls(
                uiState = uiState,
                onPauseAll = actions.batch.pauseAll,
                onResumeAll = actions.batch.resumeAll,
                onRetryAll = actions.batch.retryAllFailed,
                onCleanCompleted = onCleanCompleted,
                horizontalPadding = horizontalPadding,
            )
        }
    }

    header("dl_collapsible_filters") {
        DownloadsExtraFiltersPanel(
            uiState = uiState,
            actions = actions,
            onOpenGroupManager = onOpenGroupManager,
            horizontalPadding = horizontalPadding,
        )
    }
}
