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
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule

@Stable
internal class ShelfHubControls(
    showCreateShelfSheet: MutableState<Boolean>,
    editingShelf: MutableState<Shelf?>,
    deletingShelf: MutableState<Shelf?>,
    showCreateSmartShelfSheet: MutableState<Boolean>,
    editingSmartShelf: MutableState<SmartShelf?>,
    deletingSmartShelf: MutableState<SmartShelf?>,
    shelvesPane: MutableState<ShelvesPane>,
) {
    var showCreateShelfSheet by showCreateShelfSheet
    var editingShelf by editingShelf
    var deletingShelf by deletingShelf
    var showCreateSmartShelfSheet by showCreateSmartShelfSheet
    var editingSmartShelf by editingSmartShelf
    var deletingSmartShelf by deletingSmartShelf
    var shelvesPane by shelvesPane
}

@Composable
internal fun rememberShelfHubControls(
    openFavorites: Boolean,
    siteId: SiteId?,
): ShelfHubControls {
    val showCreateShelfSheetState = rememberSaveable { mutableStateOf(false) }
    val editingShelfState = remember { mutableStateOf<Shelf?>(null) }
    val deletingShelfState = remember { mutableStateOf<Shelf?>(null) }

    val showCreateSmartShelfSheetState = rememberSaveable { mutableStateOf(false) }
    val editingSmartShelfState = remember { mutableStateOf<SmartShelf?>(null) }
    val deletingSmartShelfState = remember { mutableStateOf<SmartShelf?>(null) }

    val shelvesPaneState = rememberSaveable(openFavorites, siteId?.value, saver = enumStateSaver(ShelvesPane.entries)) {
        mutableStateOf(if (openFavorites) ShelvesPane.ALL_FAVORITES else ShelvesPane.SHELF_MANAGER)
    }
    val controls = ShelfHubControls(
        showCreateShelfSheetState, editingShelfState, deletingShelfState,
        showCreateSmartShelfSheetState, editingSmartShelfState, deletingSmartShelfState,
        shelvesPaneState,
    )
    return controls
}

@Composable
internal fun ShelfHubCustomDialogs(
    onCreateShelf: (name: String, note: String, isPinned: Boolean) -> Unit,
    onUpdateShelf: (shelfId: String, name: String, note: String, isPinned: Boolean) -> Unit,
    onDeleteShelf: (String) -> Unit,
    controls: ShelfHubControls,
) {
    if (controls.showCreateShelfSheet || controls.editingShelf != null) {
        val target = controls.editingShelf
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
                controls.editingShelf = null
            },
            onDelete = if (target != null && !target.isSystem && target.id != Shelf.WATCH_LATER_ID) {
                {
                    controls.editingShelf = null
                    controls.deletingShelf = target
                }
            } else {
                null
            },
        )
    }

    controls.deletingShelf?.let { shelf ->
        LibraryConfirmBottomSheet(
            title = "删除片单「${shelf.name}」？",
            message = "片单内的作品分组关系将被移除，不会删除历史、收藏或已下载文件。",
            confirmLabel = "删除片单",
            onConfirm = { onDeleteShelf(shelf.id) },
            onDismiss = { controls.deletingShelf = null },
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
    if (controls.showCreateSmartShelfSheet || controls.editingSmartShelf != null) {
        val target = controls.editingSmartShelf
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
                controls.editingSmartShelf = null
            },
            onDelete = if (target != null) {
                {
                    controls.editingSmartShelf = null
                    controls.deletingSmartShelf = target
                }
            } else {
                null
            },
        )
    }

    controls.deletingSmartShelf?.let { smartShelf ->
        LibraryConfirmBottomSheet(
            title = "删除智能片单「${smartShelf.name}」？",
            message = "仅删除该智能规则配置，不会影响任何作品记录。",
            confirmLabel = "删除",
            onConfirm = { onDeleteSmartShelf(smartShelf.id) },
            onDismiss = { controls.deletingSmartShelf = null },
        )
    }
}

/** 「收藏与片单」分栏内部的子分栏：片单管理视图 / 全部收藏列表。 */
internal enum class ShelvesPane(val label: String) {
    SHELF_MANAGER("片单"),
    ALL_FAVORITES("全部收藏"),
}
