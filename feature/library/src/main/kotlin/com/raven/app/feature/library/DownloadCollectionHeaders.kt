package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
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
    if (!uiState.networkPolicy.isConnected) {
        header("dl_net_offline") {
            DownloadsNetworkPolicyBanners(uiState, horizontalPadding = horizontalPadding)
        }
    } else if (uiState.networkPolicy.unmeteredOnly && uiState.networkPolicy.isMetered) {
        header("dl_net_metered") {
            DownloadsNetworkPolicyBanners(uiState, horizontalPadding = horizontalPadding)
        }
    }

    if (uiState.showBatchBanner) {
        header("dl_batch_banner") {
            DownloadsBatchProgressBanner(
                progress = uiState.batchProgress,
                onCancel = actions.batch.cancelBatchEnqueue,
                onDismiss = actions.batch.dismissBatchErrors,
                horizontalPadding = horizontalPadding,
            )
        }
    }

    if (uiState.upscaleProgress.isRunning) {
        header("dl_upscale_banner") {
            DownloadsUpscaleProgressBanner(
                progress = uiState.upscaleProgress,
                onCancel = actions.tools.cancelUpscale,
                horizontalPadding = horizontalPadding,
            )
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
