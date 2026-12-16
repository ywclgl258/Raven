package com.raven.app.feature.library

import androidx.compose.runtime.Stable
import com.raven.app.core.model.SiteId

/** 搜索与媒体、完成度、站点筛选。 */
@Stable
internal class HistoryFilterActions(
    val updateSearchQuery: (String) -> Unit,
    val selectMediaFilter: (LibraryMediaFilter) -> Unit,
    val selectCompletionFilter: (ShelfCompletionFilter) -> Unit,
    val selectSiteFilter: (SiteId?) -> Unit,
    val resetFilters: () -> Unit = {},
)

/** 多选模式与批量选择。 */
@Stable
internal class HistorySelectionActions(
    val toggleSelectionMode: () -> Unit,
    val toggleSelectEntry: (HistoryEntryUi) -> Unit,
    val selectAllVisible: () -> Unit,
    val clearSelection: () -> Unit,
)

/** 单条记录删除、撤销与加入片单。 */
@Stable
internal class HistoryItemActions(
    val removeEntry: (HistoryEntryUi) -> Unit,
    val undoLastRemoval: (Long?) -> Unit,
    val dismissUndo: (Long?) -> Unit,
    val removeSelected: () -> Unit,
    val clearHistory: (SiteId?) -> Unit,
    val addEntriesToShelf: (String, List<HistoryEntryUi>) -> Unit,
    val createShelfAndAddEntries: (String, List<HistoryEntryUi>) -> Unit,
    val clearMessage: () -> Unit,
)

/**
 * Immutable event sink for the history screen, built once in [HistoryScreen] so child composables
 * never receive the ViewModel.
 */
@Stable
internal class HistoryScreenActions(
    val filters: HistoryFilterActions,
    val selection: HistorySelectionActions,
    val items: HistoryItemActions,
)

/** Builds the immutable action sink for [HistoryScreen]; call inside `remember`. */
internal fun historyScreenActions(viewModel: HistoryViewModel): HistoryScreenActions =
    HistoryScreenActions(
        filters = HistoryFilterActions(
            updateSearchQuery = viewModel::updateSearchQuery,
            selectMediaFilter = viewModel::selectMediaFilter,
            selectCompletionFilter = viewModel::selectCompletionFilter,
            selectSiteFilter = viewModel::selectSiteFilter,
            resetFilters = viewModel::resetFilters,
        ),
        selection = HistorySelectionActions(
            toggleSelectionMode = { viewModel.toggleSelectionMode() },
            toggleSelectEntry = viewModel::toggleSelectEntry,
            selectAllVisible = viewModel::selectAllVisible,
            clearSelection = viewModel::clearSelection,
        ),
        items = HistoryItemActions(
            removeEntry = viewModel::removeEntry,
            undoLastRemoval = viewModel::undoLastRemoval,
            dismissUndo = viewModel::dismissUndo,
            removeSelected = viewModel::removeSelected,
            clearHistory = viewModel::clearHistory,
            addEntriesToShelf = viewModel::addEntriesToShelf,
            createShelfAndAddEntries = viewModel::createShelfAndAddEntries,
            clearMessage = viewModel::clearMessage,
        ),
    )
