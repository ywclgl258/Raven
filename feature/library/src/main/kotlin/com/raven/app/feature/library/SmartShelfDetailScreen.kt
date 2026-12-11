package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Dynamic Rule Smart Shelf Detail Screen (`SmartShelfDetailScreen`).
 */
@Composable
fun SmartShelfDetailScreen(
    smartShelfId: String,
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: ShelfDetailViewModel = koinViewModel(
        key = "smart_shelf_detail_$smartShelfId",
        parameters = { parametersOf(ShelfDetailTarget.Smart(smartShelfId)) },
    ),
) {
    val cachedState by viewModel.uiState.collectAsStateWithLifecycle()
    val visibility by viewModel.visibility.collectAsStateWithLifecycle(initialValue = viewModel.currentVisibility())
    val uiState = resolveVisibleShelfDetailState(cachedState, visibility, viewModel.currentVisibility())

    LaunchedEffect(uiState.deleted) {
        if (uiState.deleted) navigator.navigateBack()
    }

    ShelfQueueLaunchEffect(uiState.pendingLaunch) { event -> viewModel.deliverLaunch(event, navigator) }

    ShelfDetailScreenBody(
        uiState = uiState,
        navigator = navigator,
        screenTestTag = "smart_shelf_detail_screen",
        onSearchQueryChange = viewModel::updateSearchQuery,
        onSelectViewSort = viewModel::selectViewSort,
        filterActions = ShelfDetailFilterActions(
            onSelectCompletion = viewModel::selectCompletionFilter,
            onSelectMediaKind = viewModel::selectMediaKindFilter,
            onSelectSite = viewModel::selectSiteFilter,
            onSelectAddedWindow = viewModel::selectAddedWindow,
            onResetFilters = viewModel::resetFilters,
        ),
        entryActions = ShelfDetailEntryActions(
            onMoveUp = { _, _ -> },
            onMoveDown = { _, _ -> },
            onToggleCompleted = {},
            onRemoveItem = { _, _ -> },
        ),
        queueActions = ShelfDetailQueueActions(
            onStartOnlineQueue = { viewModel.startSequentialOnline() },
            onStartOfflineQueue = { viewModel.startSequentialOffline() },
            onEnqueueMissingDownloads = viewModel::enqueueMissingDownloads,
            onCancelBatchDownload = viewModel::cancelBatchDownload,
        ),
        metadataActions = ShelfDetailMetadataActions(
            onSaveCustomMetadata = null,
            onSaveSmartMetadata = viewModel::updateSmartShelfMetadata,
            onDeleteShelf = viewModel::deleteCurrentShelf,
        ),
        onClearMessage = viewModel::clearMessage,
        modifier = modifier,
    )
}
