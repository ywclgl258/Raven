package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfFilterSpec

@Composable
internal fun ShelfDetailActionSheets(
    uiState: ShelfDetailUiState,
    navigator: LibraryNavigator,
    onSelectViewSort: (ShelfViewSort) -> Unit,
    onToggleCompleted: (ShelfEntryUi) -> Unit,
    onRemoveItem: (SiteId, String) -> Unit,
    onEnqueueMissingDownloads: () -> Unit,
    onCancelBatchDownload: () -> Unit,
    availableSorts: List<ShelfViewSort>,
    controls: ShelfDetailControls,
) {
    if (controls.showSortSheet) {
        ShelfSortBottomSheet(
            availableSorts = availableSorts,
            selectedSort = uiState.filterState.viewSort,
            isSmartShelf = uiState.isSmartShelf,
            onSelectSort = {
                onSelectViewSort(it)
                controls.showSortSheet = false
            },
            onDismiss = { controls.showSortSheet = false },
        )
    }

    // Offline Preparation Bottom Sheet
    if (controls.showOfflinePrepSheet) {
        ShelfOfflinePreparationSheet(
            summary = uiState.offlinePrep,
            batchProgress = uiState.batchProgress,
            onEnqueueMissing = onEnqueueMissingDownloads,
            onCancelBatch = onCancelBatchDownload,
            onOpenDownloads = {
                controls.showOfflinePrepSheet = false
                navigator.openDownloads()
            },
            onDismiss = { controls.showOfflinePrepSheet = false },
        )
    }

    // Per-entry Action Sheet
    controls.activeEntryMenu?.let { entry ->
        ShelfEntryActionSheet(
            entry = entry,
            isCustomShelf = !uiState.isSmartShelf,
            onOpenOnline = {
                navigator.openMedia(entry.mediaItem, startPage = entry.resumePage)
            },
            onOpenOffline = if (entry.isOfflineReady) {
                { navigator.openMedia(entry.mediaItem, offlineOnly = true, startPage = entry.resumePage) }
            } else {
                null
            },
            onToggleCompleted = { onToggleCompleted(entry) },
            onRemove = { onRemoveItem(entry.siteId, entry.mediaId) },
            onDismiss = { controls.activeEntryMenu = null },
        )
    }
}

@Composable
internal fun ShelfDetailEditSheets(
    uiState: ShelfDetailUiState,
    onSaveCustomMetadata: ((name: String, note: String, isPinned: Boolean, coverKey: String?, clearCover: Boolean) -> Unit)?,
    onSaveSmartMetadata: ((name: String, rule: com.raven.app.core.model.SmartShelfRule, kind: MediaKind?, siteId: SiteId?, isPinned: Boolean, filterSpec: SmartShelfFilterSpec) -> Unit)?,
    onDeleteShelf: () -> Unit,
    controls: ShelfDetailControls,
) {
    if (controls.showEditSheet) {
        if (!uiState.isSmartShelf && uiState.shelf != null && onSaveCustomMetadata != null) {
            ShelfMetadataEditBottomSheet(
                shelf = uiState.shelf,
                entries = uiState.allEntries,
                onSave = onSaveCustomMetadata,
                onDelete = if (!uiState.shelf.isSystem && uiState.shelf.id != Shelf.WATCH_LATER_ID) {
                    {
                        controls.showEditSheet = false
                        controls.showDeleteConfirm = true
                    }
                } else {
                    null
                },
                onDismiss = { controls.showEditSheet = false },
            )
        } else if (uiState.isSmartShelf && uiState.smartShelf != null && onSaveSmartMetadata != null) {
            SmartShelfEditorBottomSheet(
                editingShelf = uiState.smartShelf,
                siteOptions = uiState.allSiteOptions,
                onSave = onSaveSmartMetadata,
                onDelete = {
                    controls.showEditSheet = false
                    controls.showDeleteConfirm = true
                },
                onDismiss = { controls.showEditSheet = false },
            )
        }
    }

    if (controls.showDeleteConfirm) {
        com.raven.app.core.designsystem.component.RavenConfirmDialog(
            onDismissRequest = { controls.showDeleteConfirm = false },
            title = "删除「${uiState.title}」？",
            message = if (uiState.isSmartShelf) {
                "仅删除该智能片单规则，不影响任何作品数据。"
            } else {
                "片单分组将被删除，历史记录、收藏与离线下载均会保留。"
            },
            confirmLabel = "确认删除",
            destructive = true,
            onConfirm = {
                controls.showDeleteConfirm = false
                onDeleteShelf()
            },
        )
    }
}
