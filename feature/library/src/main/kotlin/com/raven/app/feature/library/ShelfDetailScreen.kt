package com.raven.app.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.designsystem.component.ravenDismissImeOnScroll
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.theme.LocalRavenColors
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Custom & Built-In Watch Later Shelf Detail Screen (`ShelfDetailScreen`).
 */
@Composable
fun ShelfDetailScreen(
    shelfId: String,
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: ShelfDetailViewModel = koinViewModel(
        key = "shelf_detail_$shelfId",
        parameters = { parametersOf(ShelfDetailTarget.Custom(shelfId)) },
    ),
) {
    val cachedState by viewModel.uiState.collectAsStateWithLifecycle()
    val visibility by viewModel.visibility.collectAsStateWithLifecycle(initialValue = viewModel.currentVisibility())
    val currentVisibility = viewModel.currentVisibility()
    val uiState = resolveVisibleShelfDetailState(cachedState, visibility, currentVisibility)

    LaunchedEffect(uiState.deleted) {
        if (uiState.deleted) navigator.navigateBack()
    }

    ShelfQueueLaunchEffect(uiState.pendingLaunch) { event -> viewModel.deliverLaunch(event, navigator) }

    ShelfDetailScreenBody(
        uiState = uiState,
        navigator = navigator,
        screenTestTag = "shelf_detail_screen",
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
            onMoveUp = viewModel::moveItemUp,
            onMoveDown = viewModel::moveItemDown,
            onToggleCompleted = viewModel::toggleItemCompleted,
            onRemoveItem = viewModel::removeItem,
            onToggleSelectionMode = { viewModel.toggleSelectionMode() },
            onToggleSelectEntry = viewModel::toggleSelectEntry,
            onSelectAllVisible = viewModel::selectAllVisible,
            onClearSelection = viewModel::clearSelection,
            onRemoveSelected = viewModel::removeSelected,
            onMarkSelectedCompleted = viewModel::markSelectedCompleted,
        ),
        queueActions = ShelfDetailQueueActions(
            onStartOnlineQueue = { viewModel.startSequentialOnline() },
            onStartOfflineQueue = { viewModel.startSequentialOffline() },
            onEnqueueMissingDownloads = viewModel::enqueueMissingDownloads,
            onCancelBatchDownload = viewModel::cancelBatchDownload,
        ),
        metadataActions = ShelfDetailMetadataActions(
            onSaveCustomMetadata = viewModel::updateCustomShelfMetadata,
            onSaveSmartMetadata = null,
            onDeleteShelf = viewModel::deleteCurrentShelf,
        ),
        onClearMessage = viewModel::clearMessage,
        modifier = modifier,
    )
}

@Composable
internal fun ShelfDetailScreenBody(
    uiState: ShelfDetailUiState,
    navigator: LibraryNavigator,
    screenTestTag: String,
    onSearchQueryChange: (String) -> Unit,
    onSelectViewSort: (ShelfViewSort) -> Unit,
    filterActions: ShelfDetailFilterActions,
    entryActions: ShelfDetailEntryActions,
    queueActions: ShelfDetailQueueActions,
    metadataActions: ShelfDetailMetadataActions,
    onClearMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val controls = rememberShelfDetailControls()
    val effectiveSearchExpanded = controls.searchExpanded || uiState.filterState.searchQuery.isNotEmpty()
    val listState = rememberLazyListState()
    val scrollFractionState = rememberRavenTopBarScrollFraction(listState)
    val density = LocalDensity.current
    val topBarHeightPx = remember { mutableIntStateOf(0) }
    val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
    val listTopPadding = if (topBarHeightPx.intValue > 0) {
        with(density) { topBarHeightPx.intValue.toDp() } + 8.dp
    } else {
        fallbackTopPadding
    }
    val topBarFrostedFractionProvider: () -> Float = remember(effectiveSearchExpanded, scrollFractionState) {
        { if (effectiveSearchExpanded) 1f else scrollFractionState.value }
    }
    val scrollState = ShelfDetailScrollState(
        effectiveSearchExpanded = effectiveSearchExpanded, listState = listState, listTopPadding = listTopPadding,
        topBarFrostedFractionProvider = topBarFrostedFractionProvider,
        topBarHeightPx = topBarHeightPx,
    )

    val availableSorts = remember(uiState.isSmartShelf) {
        if (uiState.isSmartShelf) {
            listOf(ShelfViewSort.NEWEST, ShelfViewSort.OLDEST, ShelfViewSort.TITLE_AZ)
        } else {
            ShelfViewSort.entries
        }
    }
    BackHandler(enabled = uiState.selectionMode, onBack = entryActions.onClearSelection)
    LaunchedEffect(uiState.canManualReorder, uiState.selectionMode) {
        if (!uiState.canManualReorder || uiState.selectionMode) controls.reorderMode = false
    }

    ShelfDetailContent(
        uiState = uiState, navigator = navigator, screenTestTag = screenTestTag,
        onSearchQueryChange = onSearchQueryChange, filterActions = filterActions,
        entryActions = entryActions,
        onStartOnlineQueue = queueActions.onStartOnlineQueue, onStartOfflineQueue = queueActions.onStartOfflineQueue,
        onClearMessage = onClearMessage, modifier = modifier.ravenDismissImeOnScroll(), scrollState = scrollState, controls = controls,
    )

    // View Sort Bottom Sheet (never overwrites manual order)
    ShelfDetailActionSheets(
        uiState = uiState, navigator = navigator, onSelectViewSort = onSelectViewSort,
        onToggleCompleted = entryActions.onToggleCompleted, onRemoveItem = entryActions.onRemoveItem,
        onEnqueueMissingDownloads = queueActions.onEnqueueMissingDownloads,
        onCancelBatchDownload = queueActions.onCancelBatchDownload, availableSorts = availableSorts,
        controls = controls,
    )
    // Edit Sheet (Custom Shelf Metadata w/ Custom Cover vs Smart Shelf Editor)
    ShelfDetailEditSheets(
        uiState = uiState, onSaveCustomMetadata = metadataActions.onSaveCustomMetadata,
        onSaveSmartMetadata = metadataActions.onSaveSmartMetadata, onDeleteShelf = metadataActions.onDeleteShelf,
        controls = controls,
    )
}

/**
 * Guards against rendering detail content for a stale private-library visibility policy while the
 * lifecycle-gated content collector is still settling.
 */
internal fun resolveVisibleShelfDetailState(
    cached: ShelfDetailUiState,
    visibility: PrivateLibraryVisibility?,
    currentVisibility: PrivateLibraryVisibility?,
): ShelfDetailUiState =
    if (cached.visibility == visibility && visibility == currentVisibility) cached
    else ShelfDetailUiState(isSmartShelf = cached.isSmartShelf, filterState = cached.filterState)

@Composable
internal fun ShelfQueueLaunchEffect(
    event: ShelfQueueLaunchEvent?,
    onLaunch: suspend (ShelfQueueLaunchEvent) -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnLaunch by rememberUpdatedState(onLaunch)
    LaunchedEffect(lifecycle, event) {
        if (event != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            currentOnLaunch(event)
        }
    }
}
