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
    actions: DownloadsScreenActions,
    uiState: DownloadsUiState,
    controls: DownloadsScreenControls,
) {
    val liveMenuTarget = controls.activeMenuTarget?.let { target -> uiState.allItems.firstOrNull { it.id == target.id } }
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
                { actions.item.pause(item.id) }
            } else {
                null
            },
            onResume = if (item.status == DownloadStatus.PAUSED) {
                { actions.item.resume(item.id) }
            } else {
                null
            },
            onRetry = if (item.status.needsAttention()) {
                { actions.item.retry(item.id) }
            } else {
                null
            },
            onPrioritize = if (canReorder) {
                { actions.item.prioritize(item.id) }
            } else {
                null
            },
            onMoveUp = if (canReorder) {
                { actions.item.movePriority(item.id, +1) }
            } else {
                null
            },
            onMoveDown = if (canReorder) {
                { actions.item.movePriority(item.id, -1) }
            } else {
                null
            },
            onEditGroup = { controls.groupEditTarget = item },
            onEditMetadata = { actions.tools.openMetadataEditor(item) },
            onInspectIntegrity = if (item.kind != DownloadKind.VIDEO) {
                { actions.item.inspectIntegrity(item) }
            } else {
                null
            },
            onUpscale = if (item.isUpscalableGallery() && item.status == DownloadStatus.COMPLETED) {
                {
                    controls.activeMenuTarget = null
                    controls.upscaleConfirmTargets = listOf(item)
                }
            } else {
                null
            },
            onDelete = { controls.deleteConfirmTarget = item },
            onTogglePinnedKeep = { actions.item.togglePinnedKeep(item) },
            onCancelQueued = if (item.status.isInProgressBucket()) {
                { actions.item.cancelQueued(item) }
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
    actions: DownloadsScreenActions,
    uiState: DownloadsUiState,
    controls: DownloadsScreenControls,
) {
    controls.groupEditTarget?.let { item ->
        DownloadGroupEditorSheet(
            item = item,
            existingGroups = uiState.availableGroups,
            onSave = { group -> actions.groups.setGroup(item.id, group) },
            onDismiss = { controls.groupEditTarget = null },
        )
    }

    // Integrity Audit & Repair Sheet
    uiState.integrityState?.let { state ->
        GalleryIntegrityAuditSheet(
            state = state,
            onRepair = { actions.item.repairGallery(state.item) },
            onDismiss = actions.item.dismissIntegritySheet,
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
                actions.item.delete(item)
            },
        )
    }

    // Offline upscale confirmation (also serves as the performance warning).
    controls.upscaleConfirmTargets?.let { targets ->
        RavenConfirmDialog(
            onDismissRequest = { controls.upscaleConfirmTargets = null },
            title = "离线超分处理",
            message = buildString {
                append("将对 ${targets.size} 个作品的已下载页逐页 AI 超分并写入本地缓存。\n\n")
                append("每页约占 GPU 2–5 秒并持续耗电，长作品耗时较长；建议在充电或空闲时进行。")
                append("完成后阅读这些作品会即时显示高清图，不再边读边算，滑动更流畅。")
            },
            confirmLabel = "开始超分",
            onConfirm = {
                val batch = targets
                controls.upscaleConfirmTargets = null
                actions.selection.clearSelection()
                actions.tools.startUpscale(batch)
            },
        )
    }
}
