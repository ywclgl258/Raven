package com.raven.app.feature.library

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadMenuSheet(
    navigator: LibraryNavigator,
    viewModel: DownloadsViewModel,
    uiState: DownloadsUiState,
    controls: DownloadsScreenControls,
) {
    val liveMenuTarget = controls.activeMenuTarget?.let { target -> uiState.allItems.firstOrNull { it.id == target.id } }
    controls.activeMenuTarget?.let { target ->
        android.util.Log.i(
            "RAVEN_DIAG",
            "menuTarget=" + target.id + " found=" + uiState.allItems.any { it.id == target.id } + " items=" + uiState.allItems.size,
        )
    }
    liveMenuTarget?.let { item ->
        val canReorder = if (item.kind == DownloadKind.VIDEO) {
            item.status == DownloadStatus.QUEUED
        } else {
            item.status.isInProgressBucket()
        }
        DownloadItemActionSheet(
            item = item,
            siteLabel = uiState.siteLabels[item.siteId] ?: item.siteId.value,
            onOpenOffline = if (item.status == DownloadStatus.COMPLETED) {
                { openDownloadedItem(navigator, item) }
            } else {
                null
            },
            onPause = if (item.status.isActiveTransfer()) {
                { viewModel.pause(item.id) }
            } else {
                null
            },
            onResume = if (item.status == DownloadStatus.PAUSED) {
                { viewModel.resume(item.id) }
            } else {
                null
            },
            onRetry = if (item.status.needsAttention()) {
                { viewModel.retry(item.id) }
            } else {
                null
            },
            onPrioritize = if (canReorder) {
                { viewModel.prioritize(item.id) }
            } else {
                null
            },
            onMoveUp = if (canReorder) {
                { viewModel.movePriority(item.id, +1) }
            } else {
                null
            },
            onMoveDown = if (canReorder) {
                { viewModel.movePriority(item.id, -1) }
            } else {
                null
            },
            onEditGroup = { controls.groupEditTarget = item },
            onInspectIntegrity = if (item.kind != DownloadKind.VIDEO) {
                { viewModel.inspectIntegrity(item) }
            } else {
                null
            },
            onDelete = { controls.deleteConfirmTarget = item },
            onTogglePinnedKeep = { viewModel.togglePinnedKeep(item) },
            onCancelQueued = if (item.status.isInProgressBucket()) {
                { viewModel.cancelQueued(item) }
            } else {
                null
            },
            onDismiss = { controls.activeMenuTarget = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadItemDialogs(
    viewModel: DownloadsViewModel,
    uiState: DownloadsUiState,
    controls: DownloadsScreenControls,
) {
    controls.groupEditTarget?.let { item ->
        DownloadGroupEditorSheet(
            item = item,
            existingGroups = uiState.availableGroups,
            onSave = { group -> viewModel.setGroup(item.id, group) },
            onDismiss = { controls.groupEditTarget = null },
        )
    }

    // Integrity Audit & Repair Sheet
    uiState.integrityState?.let { state ->
        GalleryIntegrityAuditSheet(
            state = state,
            onRepair = { viewModel.repairGallery(state.item) },
            onDismiss = viewModel::dismissIntegritySheet,
        )
    }

    // Delete Confirmation Sheet
    controls.deleteConfirmTarget?.let { item ->
        RavenConfirmDialog(
            onDismissRequest = { controls.deleteConfirmTarget = null },
            title = "删除下载「${item.title}」？",
            message = if (item.pinnedKeep) {
                "该下载已标记为「保留」。确认后将移除下载记录并清理对应的本地缓存文件。"
            } else {
                "将移除下载记录并清理对应的本地缓存文件。"
            },
            confirmLabel = "确认删除",
            destructive = true,
            onConfirm = {
                controls.deleteConfirmTarget = null
                viewModel.delete(item)
            },
        )
    }
}
