package com.raven.app.feature.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import androidx.compose.foundation.layout.ColumnScope

@Composable
internal fun HistoryUndoEffect(
    viewModel: HistoryViewModel,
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
            SnackbarResult.ActionPerformed -> viewModel.undoLastRemoval(expectedToken = token)
            SnackbarResult.Dismissed -> viewModel.dismissUndo(expectedToken = token)
        }
    }
}

@Composable
internal fun ConfirmHistoryRemoval(
    viewModel: HistoryViewModel,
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
            viewModel.removeSelected()
        },
    )
}

@Composable
internal fun ColumnScope.HistorySelectionBar(
    viewModel: HistoryViewModel,
    uiState: HistoryUiState,
    onPickShelf: (List<HistoryEntryUi>) -> Unit,
    onConfirmRemove: () -> Unit,
) {
    val motionReduced = com.raven.app.core.designsystem.theme.LocalMotionReduced.current
    AnimatedVisibility(
        visible = uiState.selectionMode,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            expandVertically(tween(200, easing = com.raven.app.core.designsystem.theme.RavenMotion.HarmonyDecelerationEasing)) +
                fadeIn(tween(160))
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            shrinkVertically(tween(170, easing = com.raven.app.core.designsystem.theme.RavenMotion.HarmonyDecelerationEasing)) +
                fadeOut(tween(120))
        },
    ) {
        val selectedItems = uiState.entries.filter { it.compositeKey in uiState.selectedKeys }
        LibrarySelectionActionBar(
            selectedCount = selectedItems.size,
            onSelectAll = viewModel::selectAllVisible,
            onClearSelection = viewModel::clearSelection,
            onAddToShelf = {
                if (selectedItems.isNotEmpty()) onPickShelf(selectedItems)
            },
            onDeleteSelected = {
                // 批量移除会连带整部作品的全部章节，必须先让用户确认影响范围。
                if (selectedItems.isNotEmpty()) onConfirmRemove()
            },
        )
    }
}

@Composable
internal fun HistoryShelfPicker(
    viewModel: HistoryViewModel,
    uiState: HistoryUiState,
    onDismiss: () -> Unit,
    targets: List<HistoryEntryUi>,
) {
    ShelfPickerBottomSheet(
        shelves = uiState.shelves,
        itemCount = targets.size,
        onSelectShelf = { shelfId -> viewModel.addEntriesToShelf(shelfId, targets) },
        onCreateAndAdd = { name -> viewModel.createShelfAndAddEntries(name, targets) },
        onDismiss = { onDismiss() },
    )
}

@Composable
internal fun ConfirmClearHistory(
    viewModel: HistoryViewModel,
    uiState: HistoryUiState,
    onDismiss: () -> Unit,
) {
    val targetSite = uiState.siteFilter
    val siteLabel = targetSite?.let { sid ->
        uiState.siteOptions.firstOrNull { it.siteId == sid }?.label ?: sid.value
    }
    RavenConfirmDialog(
        onDismissRequest = { onDismiss() },
        title = if (siteLabel != null) "清空「$siteLabel」历史记录？" else "清空全部历史记录？",
        message = "观看与阅读进度记录将被永久清除，片单与收藏不受影响。",
        confirmLabel = "确认清空",
        destructive = true,
        onConfirm = {
            onDismiss()
            viewModel.clearHistory(targetSite)
        },
    )
}
