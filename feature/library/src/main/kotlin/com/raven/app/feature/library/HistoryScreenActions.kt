package com.raven.app.feature.library

import androidx.compose.runtime.Stable
import com.raven.app.core.model.SiteId

/**
 * Immutable event sink for the history screen, built once in [HistoryScreen] so child composables
 * never receive the ViewModel.
 */
@Stable
internal class HistoryScreenActions(
    val updateSearchQuery: (String) -> Unit,
    val selectMediaFilter: (LibraryMediaFilter) -> Unit,
    val selectCompletionFilter: (ShelfCompletionFilter) -> Unit,
    val selectSiteFilter: (SiteId?) -> Unit,
    val toggleSelectionMode: () -> Unit,
    val toggleSelectEntry: (HistoryEntryUi) -> Unit,
    val selectAllVisible: () -> Unit,
    val clearSelection: () -> Unit,
    val removeEntry: (HistoryEntryUi) -> Unit,
    val undoLastRemoval: (Long?) -> Unit,
    val dismissUndo: (Long?) -> Unit,
    val removeSelected: () -> Unit,
    val clearHistory: (SiteId?) -> Unit,
    val addEntriesToShelf: (String, List<HistoryEntryUi>) -> Unit,
    val createShelfAndAddEntries: (String, List<HistoryEntryUi>) -> Unit,
    val clearMessage: () -> Unit,
)

/** Builds the immutable action sink for [HistoryScreen]; call inside `remember`. */
internal fun historyScreenActions(viewModel: HistoryViewModel): HistoryScreenActions =
    HistoryScreenActions(
        updateSearchQuery = viewModel::updateSearchQuery,
        selectMediaFilter = viewModel::selectMediaFilter,
        selectCompletionFilter = viewModel::selectCompletionFilter,
        selectSiteFilter = viewModel::selectSiteFilter,
        toggleSelectionMode = { viewModel.toggleSelectionMode() },
        toggleSelectEntry = viewModel::toggleSelectEntry,
        selectAllVisible = viewModel::selectAllVisible,
        clearSelection = viewModel::clearSelection,
        removeEntry = viewModel::removeEntry,
        undoLastRemoval = viewModel::undoLastRemoval,
        dismissUndo = viewModel::dismissUndo,
        removeSelected = viewModel::removeSelected,
        clearHistory = viewModel::clearHistory,
        addEntriesToShelf = viewModel::addEntriesToShelf,
        createShelfAndAddEntries = viewModel::createShelfAndAddEntries,
        clearMessage = viewModel::clearMessage,
    )
