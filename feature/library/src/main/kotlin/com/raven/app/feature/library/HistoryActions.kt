package com.raven.app.feature.library

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun HistoryUndoEffect(
    actions: HistoryScreenActions,
    uiState: HistoryUiState,
    snackbarHost: SnackbarHostState,
) {
    LaunchedEffect(uiState.undoAvailable, uiState.undoToken) {
        if (!uiState.undoAvailable) return@LaunchedEffect
        val token = uiState.undoToken
        val result = snackbarHost.showSnackbar(
            message = "已删除该条历史记录",
            actionLabel = "撤销",
            duration = SnackbarDuration.Long,
        )
        when (result) {
            SnackbarResult.ActionPerformed -> actions.items.undoLastRemoval(token)
            SnackbarResult.Dismissed -> actions.items.dismissUndo(token)
        }
    }
}

@Composable
internal fun ConfirmHistoryRemoval(
    actions: HistoryScreenActions,
    uiState: HistoryUiState,
    onDismiss: () -> Unit,
) {
    RavenConfirmDialog(
        onDismissRequest = { onDismiss() },
        title = "移除所选历史？",
        message = "将从历史记录中移除 ${uiState.selectedKeys.size} 项，连载作品会连同各话的阅读进度一起删除。",
        confirmLabel = "移除",
        destructive = true,
        onConfirm = {
            onDismiss()
            actions.items.removeSelected()
        },
    )
}

@Composable
internal fun BoxScope.HistorySelectionToolbar(
    actions: HistoryScreenActions,
    uiState: HistoryUiState,
    onPickShelf: (List<HistoryEntryUi>) -> Unit,
    onConfirmRemove: () -> Unit,
) {
    if (uiState.selectionMode) {
        val selectedItems = remember(uiState.entries, uiState.selectedKeys) {
            uiState.entries.filter { it.compositeKey in uiState.selectedKeys }
        }
        RavenFloatingToolbar(
            selectedCount = selectedItems.size,
            onClearSelection = actions.selection.clearSelection,
            actions = listOf(
                RavenToolbarAction(
                    id = "select_all",
                    label = "全选",
                    icon = RavenIcons.Outlined.SelectAll,
                    enabled = uiState.entries.isNotEmpty(),
                    onClick = actions.selection.selectAllVisible,
                ),
                RavenToolbarAction(
                    id = "add_to_shelf",
                    label = "加入片单",
                    icon = RavenIcons.Outlined.BookmarkBorder,
                    enabled = selectedItems.isNotEmpty(),
                    onClick = { if (selectedItems.isNotEmpty()) onPickShelf(selectedItems) },
                ),
                RavenToolbarAction(
                    id = "delete",
                    label = "移除",
                    icon = RavenIcons.Outlined.DeleteOutline,
                    destructive = true,
                    enabled = selectedItems.isNotEmpty(),
                    onClick = {
                        // 批量移除会连带整部作品的全部章节，必须先让用户确认影响范围。
                        if (selectedItems.isNotEmpty()) onConfirmRemove()
                    },
                ),
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .testTag("history_floating_toolbar"),
        )
    }
}

@Composable
internal fun HistoryShelfPicker(
    actions: HistoryScreenActions,
    uiState: HistoryUiState,
    onDismiss: () -> Unit,
    targets: List<HistoryEntryUi>,
) {
    ShelfPickerBottomSheet(
        shelves = uiState.shelves,
        itemCount = targets.size,
        onSelectShelf = { shelfId -> actions.items.addEntriesToShelf(shelfId, targets) },
        onCreateAndAdd = { name -> actions.items.createShelfAndAddEntries(name, targets) },
        onDismiss = { onDismiss() },
    )
}

@Composable
internal fun ConfirmClearHistory(
    actions: HistoryScreenActions,
    uiState: HistoryUiState,
    onDismiss: () -> Unit,
) {
    val targetSite = uiState.siteFilter
    val siteLabel = targetSite?.let { sid ->
        uiState.siteOptions.firstOrNull { it.siteId == sid }?.label ?: sid.value
    }
    RavenConfirmDialog(
        onDismissRequest = { onDismiss() },
        title = if (siteLabel != null) "清空「$siteLabel」可见历史记录？" else "清空所有站点的可见历史记录？",
        message = "当前可见的观看与阅读进度将被永久清除。",
        confirmLabel = "确认清空",
        destructive = true,
        onConfirm = {
            onDismiss()
            actions.items.clearHistory(targetSite)
        },
    )
}
