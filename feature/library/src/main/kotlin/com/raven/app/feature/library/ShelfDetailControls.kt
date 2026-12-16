package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

@Stable
internal class ShelfDetailControls(
    showFilters: MutableState<Boolean>,
    searchExpanded: MutableState<Boolean>,
    reorderMode: MutableState<Boolean>,
    showSortSheet: MutableState<Boolean>,
    showOfflinePrepSheet: MutableState<Boolean>,
    showEditSheet: MutableState<Boolean>,
    showDeleteConfirm: MutableState<Boolean>,
    activeEntryMenu: MutableState<ShelfEntryUi?>,
) {
    var showFilters by showFilters
    var searchExpanded by searchExpanded
    var reorderMode by reorderMode
    var showSortSheet by showSortSheet
    var showOfflinePrepSheet by showOfflinePrepSheet
    var showEditSheet by showEditSheet
    var showDeleteConfirm by showDeleteConfirm
    var activeEntryMenu by activeEntryMenu
}

@Composable
internal fun rememberShelfDetailControls(): ShelfDetailControls {
    val showFiltersState = rememberSaveable { mutableStateOf(false) }
    val searchExpandedState = rememberSaveable { mutableStateOf(false) }
    val reorderModeState = rememberSaveable { mutableStateOf(false) }
    val showSortSheetState = rememberSaveable { mutableStateOf(false) }
    val showOfflinePrepSheetState = rememberSaveable { mutableStateOf(false) }
    val showEditSheetState = rememberSaveable { mutableStateOf(false) }
    val showDeleteConfirmState = rememberSaveable { mutableStateOf(false) }
    val activeEntryMenuState = remember { mutableStateOf<ShelfEntryUi?>(null) }
    val controls = ShelfDetailControls(
        showFiltersState, searchExpandedState, reorderModeState, showSortSheetState, showOfflinePrepSheetState,
        showEditSheetState, showDeleteConfirmState, activeEntryMenuState,
    )
    return controls
}
