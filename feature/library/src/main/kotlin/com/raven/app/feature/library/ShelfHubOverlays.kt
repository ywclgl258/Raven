package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule

@Stable
internal class ShelfHubControls(
    showCreateShelfSheet: MutableState<Boolean>,
    editingShelfId: MutableState<String?>,
    deletingShelfId: MutableState<String?>,
    showCreateSmartShelfSheet: MutableState<Boolean>,
    editingSmartShelfId: MutableState<String?>,
    deletingSmartShelfId: MutableState<String?>,
    shelvesPane: MutableState<ShelvesPane>,
) {
    var showCreateShelfSheet by showCreateShelfSheet
    var editingShelfId by editingShelfId
    var deletingShelfId by deletingShelfId
    var showCreateSmartShelfSheet by showCreateSmartShelfSheet
    var editingSmartShelfId by editingSmartShelfId
    var deletingSmartShelfId by deletingSmartShelfId
    var shelvesPane by shelvesPane
}

@Composable
internal fun rememberShelfHubControls(
    openFavorites: Boolean,
    siteId: SiteId?,
): ShelfHubControls {
    val showCreateShelfSheetState = rememberSaveable { mutableStateOf(false) }
    val editingShelfIdState = remember { mutableStateOf<String?>(null) }
    val deletingShelfIdState = remember { mutableStateOf<String?>(null) }

    val showCreateSmartShelfSheetState = rememberSaveable { mutableStateOf(false) }
    val editingSmartShelfIdState = remember { mutableStateOf<String?>(null) }
    val deletingSmartShelfIdState = remember { mutableStateOf<String?>(null) }

    val shelvesPaneState = rememberSaveable(openFavorites, siteId?.value, saver = enumStateSaver(ShelvesPane.entries)) {
        mutableStateOf(if (openFavorites) ShelvesPane.ALL_FAVORITES else ShelvesPane.SHELF_MANAGER)
    }
    val controls = ShelfHubControls(
        showCreateShelfSheetState, editingShelfIdState, deletingShelfIdState,
        showCreateSmartShelfSheetState, editingSmartShelfIdState, deletingSmartShelfIdState,
        shelvesPaneState,
    )
    return controls
}

@Composable
internal fun ShelfHubCustomDialogs(
    uiState: LibraryHubUiState,
    onCreateShelf: (name: String, note: String, isPinned: Boolean) -> Unit,
    onUpdateShelf: (shelfId: String, name: String, note: String, isPinned: Boolean) -> Unit,
    onDeleteShelf: (String) -> Unit,
    controls: ShelfHubControls,
) {
    val target = uiState.shelves.firstOrNull { it.shelf.id == controls.editingShelfId }?.shelf
    if (controls.showCreateShelfSheet || target != null) {
        ShelfEditorBottomSheet(
            editingShelf = target,
            onSave = { name, note, isPinned ->
                if (target == null) {
                    onCreateShelf(name, note, isPinned)
                } else {
                    onUpdateShelf(target.id, name, note, isPinned)
                }
            },
            onDismiss = {
                controls.showCreateShelfSheet = false
                controls.editingShelfId = null
            },
            onDelete = if (target != null && !target.isSystem && target.id != Shelf.WATCH_LATER_ID) {
                {
                    controls.editingShelfId = null
                    controls.deletingShelfId = target.id
                }
            } else {
                null
            },
        )
    }

    uiState.shelves.firstOrNull { it.shelf.id == controls.deletingShelfId }?.shelf?.let { shelf ->
        LibraryConfirmBottomSheet(
            title = "删除片单「${shelf.name}」？",
            message = "片单内的作品分组关系将被移除，不会删除历史、收藏或已下载文件。",
            confirmLabel = "删除片单",
            onConfirm = { onDeleteShelf(shelf.id) },
            onDismiss = { controls.deletingShelfId = null },
        )
    }
}

@Composable
internal fun ShelfHubSmartDialogs(
    uiState: LibraryHubUiState,
    onSaveSmartShelf: (
        id: String,
        name: String,
        rule: SmartShelfRule,
        mediaKindFilter: MediaKind?,
        siteIdFilter: SiteId?,
        isPinned: Boolean,
        filterSpec: SmartShelfFilterSpec,
    ) -> Unit,
    onDeleteSmartShelf: (String) -> Unit,
    siteId: SiteId?,
    controls: ShelfHubControls,
) {
    val target = uiState.smartShelves.firstOrNull { it.smartShelf.id == controls.editingSmartShelfId }?.smartShelf
    if (controls.showCreateSmartShelfSheet || target != null) {
        SmartShelfEditorBottomSheet(
            editingShelf = target,
            siteOptions = uiState.allSiteOptions,
            onSave = { name, rule, mediaKind, siteId, isPinned, filterSpec ->
                onSaveSmartShelf(
                    target?.id.orEmpty(),
                    name,
                    rule,
                    mediaKind,
                    siteId,
                    isPinned,
                    filterSpec,
                )
            },
            onDismiss = {
                controls.showCreateSmartShelfSheet = false
                controls.editingSmartShelfId = null
            },
            onDelete = if (target != null) {
                {
                    controls.editingSmartShelfId = null
                    controls.deletingSmartShelfId = target.id
                }
            } else {
                null
            },
        )
    }

    uiState.smartShelves.firstOrNull { it.smartShelf.id == controls.deletingSmartShelfId }?.smartShelf?.let { smartShelf ->
        LibraryConfirmBottomSheet(
            title = "删除智能片单「${smartShelf.name}」？",
            message = "仅删除该智能规则配置，不会影响任何作品记录。",
            confirmLabel = "删除",
            onConfirm = { onDeleteSmartShelf(smartShelf.id) },
            onDismiss = { controls.deletingSmartShelfId = null },
        )
    }
}

/** 「收藏与片单」分栏内部的子分栏：片单管理视图 / 全部收藏列表。 */
internal enum class ShelvesPane(val label: String) {
    SHELF_MANAGER("片单"),
    ALL_FAVORITES("全部收藏"),
}
