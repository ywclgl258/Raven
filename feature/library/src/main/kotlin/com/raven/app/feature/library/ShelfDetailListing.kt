package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId

internal fun LazyListScope.shelfFilterItem(
    uiState: ShelfDetailUiState,
    onSelectCompletion: (ShelfCompletionFilter) -> Unit,
    onSelectMediaKind: (MediaKind?) -> Unit,
    onSelectSite: (SiteId?) -> Unit,
    onSelectAddedWindow: (ShelfAddedWindow) -> Unit,
    onResetFilters: () -> Unit,
    controls: ShelfDetailControls,
) {
    if (uiState.totalItemCount == 0 && !uiState.filterState.hasActiveFilters) return
    item(key = "shelf_search_and_filter") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ShelfDetailSearch(uiState, onResetFilters, controls)

            ShelfDetailFilterPanel(
                uiState, onSelectCompletion, onSelectMediaKind, onSelectSite, onSelectAddedWindow,
                controls,
            )
        }
    }
}

internal fun LazyListScope.shelfDetailEntries(
    uiState: ShelfDetailUiState,
    navigator: LibraryNavigator,
    onResetFilters: () -> Unit,
    entryActions: ShelfDetailEntryActions,
    controls: ShelfDetailControls,
) {
    if (uiState.visibleEntries.isEmpty()) {
        item(key = "shelf_empty") {
            RavenEmptyState(
                title = if (uiState.totalItemCount == 0) "片单内暂无作品" else "没有匹配的筛选结果",
                message = if (uiState.totalItemCount == 0) {
                    if (uiState.isSmartShelf) {
                        "暂无满足该智能片单规则的作品。"
                    } else {
                        "在任意作品卡片长按或详情页中可快速加入此片单。"
                    }
                } else {
                    "尝试调整关键词、类型、完成状态或时间范围筛选。"
                },
                actionLabel = if (uiState.filterState.hasActiveFilters) "重置筛选" else null,
                onActionClick = if (uiState.filterState.hasActiveFilters) onResetFilters else null,
            )
        }
    } else {
        val showReorderButtons = !uiState.isSmartShelf && uiState.canManualReorder && controls.reorderMode && !uiState.selectionMode
        itemsIndexed(
            items = uiState.visibleEntries,
            key = { _, entry -> entry.compositeKey },
        ) { index, entry ->
            ShelfEntryRow(
                entry = entry,
                canMoveUp = uiState.canManualReorder && index > 0,
                canMoveDown = uiState.canManualReorder && index < uiState.visibleEntries.lastIndex,
                onClick = {
                    if (uiState.selectionMode) {
                        entryActions.onToggleSelectEntry(entry)
                    } else {
                        navigator.openMedia(
                            item = entry.mediaItem,
                            startPage = entry.resumePage,
                        )
                    }
                },
                onMoveUp = { entryActions.onMoveUp(entry.siteId, entry.mediaId) },
                onMoveDown = { entryActions.onMoveDown(entry.siteId, entry.mediaId) },
                onMenuClick = { controls.activeEntryMenu = entry },
                reorderMode = showReorderButtons,
                selectionMode = uiState.selectionMode,
                selected = entry.compositeKey in uiState.selectedKeys,
                onLongClick = {
                    if (uiState.isSmartShelf) controls.activeEntryMenu = entry
                    else {
                        controls.reorderMode = false
                        entryActions.onToggleSelectEntry(entry)
                    }
                },
                modifier = libraryItemMotion().padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
internal fun ShelfDetailList(
    uiState: ShelfDetailUiState,
    navigator: LibraryNavigator,
    filterActions: ShelfDetailFilterActions,
    entryActions: ShelfDetailEntryActions,
    onStartOnlineQueue: () -> Unit,
    onStartOfflineQueue: () -> Unit,
    onClearMessage: () -> Unit,
    listState: LazyListState,
    listTopPadding: Dp,
    controls: ShelfDetailControls,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = listTopPadding, bottom = if (uiState.selectionMode) librarySelectionBottomPadding() else 104.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!uiState.message.isNullOrBlank()) {
            item(key = "shelf_msg") {
                LibraryFeedbackBanner(
                    message = uiState.message,
                    tone = RavenStatusTone.ACCENT,
                    onDismiss = onClearMessage,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        // Header metadata card (notes / smart rule / sequential CTAs)
        if (uiState.totalItemCount > 0 || uiState.note.isNotBlank() || uiState.smartShelf != null) {
            item(key = "shelf_header_card") {
                ShelfHeaderActionsCard(
                    uiState = uiState,
                    onStartOnlineQueue = onStartOnlineQueue,
                    onStartOfflineQueue = onStartOfflineQueue,
                    onOpenOfflinePrep = { controls.showOfflinePrepSheet = true },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        // Collapsible multi-filter bar (search moved to top bar)
        shelfFilterItem(
            uiState, filterActions.onSelectCompletion, filterActions.onSelectMediaKind,
            filterActions.onSelectSite, filterActions.onSelectAddedWindow,
            filterActions.onResetFilters, controls,
        )

        shelfDetailEntries(
            uiState, navigator, filterActions.onResetFilters, entryActions, controls,
        )
    }
}
