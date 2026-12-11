package com.raven.app.feature.library

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.DownloadStatus

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.DownloadsSelectionToolbar(
    actions: DownloadsScreenActions,
    uiState: DownloadsUiState,
    controls: DownloadsScreenControls,
) {
    if (uiState.selectionMode) {
        val selectedItems = remember(uiState.items, uiState.selectedIds) {
            uiState.items.filter { it.id in uiState.selectedIds }
        }
        val allSelectedPinned = selectedItems.isNotEmpty() && selectedItems.all { it.pinnedKeep }
        val upscalable = remember(selectedItems) {
            selectedItems.filter { it.isUpscalableGallery() && it.status == DownloadStatus.COMPLETED }
        }
        RavenFloatingToolbar(
            selectedCount = uiState.selectedIds.size,
            onClearSelection = actions.selection.clearSelection,
            actions = listOf(
                RavenToolbarAction(
                    id = "select_all",
                    label = "全选",
                    icon = RavenIcons.Outlined.SelectAll,
                    enabled = uiState.items.isNotEmpty(),
                    onClick = actions.selection.selectAllVisible,
                ),
                RavenToolbarAction(
                    id = "upscale",
                    label = "超分",
                    icon = RavenIcons.Outlined.HighQuality,
                    enabled = upscalable.isNotEmpty(),
                    onClick = { controls.upscaleConfirmTargets = upscalable },
                ),
                RavenToolbarAction(
                    id = "group",
                    label = "分组",
                    icon = RavenIcons.Outlined.Folder,
                    enabled = uiState.selectedIds.isNotEmpty(),
                    onClick = { controls.showBatchGroupSheet = true },
                ),
                RavenToolbarAction(
                    id = "pin",
                    label = if (allSelectedPinned) "取消保留" else "保留",
                    icon = if (allSelectedPinned) RavenIcons.Filled.Lock else RavenIcons.Outlined.Lock,
                    enabled = uiState.selectedIds.isNotEmpty(),
                    onClick = { actions.groups.batchSetPinnedKeep(!allSelectedPinned) },
                ),
                RavenToolbarAction(
                    id = "delete",
                    label = "删除",
                    icon = RavenIcons.Outlined.DeleteOutline,
                    destructive = true,
                    enabled = uiState.selectedIds.isNotEmpty(),
                    onClick = {
                        controls.includePinnedInBatchDelete = false
                        controls.showBatchDeleteConfirm = true
                    },
                ),
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .testTag("downloads_floating_toolbar"),
        )
    }
}
