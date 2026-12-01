package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import com.raven.app.core.model.DownloadItem

internal fun downloadHeaders(
    uiState: DownloadsUiState,
    viewModel: DownloadsViewModel,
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
                onCancel = viewModel::cancelBatchEnqueue,
                onDismiss = viewModel::dismissBatchErrors,
                horizontalPadding = horizontalPadding,
            )
        }
    }

    if (!uiState.message.isNullOrBlank()) {
        header("dl_msg") {
            DownloadsMessageBanner(
                message = uiState.message,
                onDismiss = viewModel::clearMessage,
                horizontalPadding = horizontalPadding,
            )
        }
    }

    header("dl_search_and_view") {
        DownloadsSearchAndPresentationRow(
            uiState = uiState,
            onQueryChange = viewModel::updateSearchQuery,
            onToggleFilters = viewModel::toggleFiltersExpanded,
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
            onSelectTab = viewModel::selectTab,
            modifier = Modifier.testTag("downloads_status_tabs"),
            horizontalPadding = horizontalPadding,
        )
    }

    if (uiState.hasBatchControls()) {
        header("dl_batch_controls") {
            DownloadsBatchControls(
                uiState = uiState,
                onPauseAll = viewModel::pauseAll,
                onResumeAll = viewModel::resumeAll,
                onRetryAll = viewModel::retryAllFailed,
                onCleanCompleted = onCleanCompleted,
                horizontalPadding = horizontalPadding,
            )
        }
    }

    header("dl_collapsible_filters") {
        DownloadsExtraFiltersPanel(
            uiState = uiState,
            viewModel = viewModel,
            onOpenGroupManager = onOpenGroupManager,
            horizontalPadding = horizontalPadding,
        )
    }
}

internal fun openOrSelectDownload(item: DownloadItem, uiState: DownloadsUiState, viewModel: DownloadsViewModel, navigator: LibraryNavigator) {
    if (uiState.selectionMode) viewModel.toggleSelection(item.id) else handleDownloadPrimaryAction(navigator, viewModel, item)
}
