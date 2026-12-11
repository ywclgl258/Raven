package com.raven.app.feature.library

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadOrganizationSheets(
    actions: DownloadsScreenActions,
    uiState: DownloadsUiState,
    controls: DownloadsScreenControls,
) {
    if (controls.showLayoutSheet) {
        DownloadLayoutSheet(
            selectedSort = uiState.sort,
            selectedGroupMode = uiState.groupMode,
            customGroupCount = uiState.groupSummaries.size,
            onSelectSort = actions.view.selectSort,
            onSelectGroupMode = actions.view.selectGroupMode,
            onManageGroups = {
                controls.showLayoutSheet = false
                controls.showGroupManager = true
            },
            onDismiss = { controls.showLayoutSheet = false },
        )
    }

    if (controls.showGroupManager) {
        DownloadGroupManagerSheet(
            groups = uiState.groupSummaries,
            onCreate = {
                controls.showGroupManager = false
                controls.showGroupCreator = true
            },
            onRename = {
                controls.showGroupManager = false
                controls.renameGroupTarget = it
            },
            onClear = {
                controls.showGroupManager = false
                controls.clearGroupTarget = it
            },
            onDismiss = { controls.showGroupManager = false },
        )
    }

    if (controls.showGroupCreator) {
        DownloadGroupCreateSheet(
            items = uiState.allItems,
            siteLabels = uiState.siteLabels,
            onSave = actions.groups.createGroup,
            onDismiss = { controls.showGroupCreator = false },
        )
    }

    controls.renameGroupTarget?.let { group ->
        DownloadGroupRenameSheet(
            group = group,
            onSave = { actions.groups.renameGroup(group.name, it) },
            onDismiss = { controls.renameGroupTarget = null },
        )
    }

    controls.clearGroupTarget?.let { group ->
        LibraryConfirmBottomSheet(
            title = "移除分组「${group.name}」？",
            message = "${group.itemCount} 个下载项将变为未分组，已有下载记录和缓存文件都会保留。",
            confirmLabel = "移除分组",
            destructive = false,
            onConfirm = { actions.groups.clearGroup(group.name) },
            onDismiss = { controls.clearGroupTarget = null },
        )
    }
}
