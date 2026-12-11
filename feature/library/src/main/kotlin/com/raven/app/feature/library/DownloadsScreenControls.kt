package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.raven.app.core.model.DownloadItem

/** 单条下载的弹层状态：分组编辑、删除确认与超分确认。 */
@Stable
internal class DownloadsItemDialogState(
    val groupEditTargetState: MutableState<DownloadItem?>,
    val deleteConfirmTargetState: MutableState<DownloadItem?>,
    val upscaleConfirmTargetsState: MutableState<List<DownloadItem>?>,
) {
    var groupEditTarget by groupEditTargetState
    var deleteConfirmTarget by deleteConfirmTargetState
    var upscaleConfirmTargets by upscaleConfirmTargetsState

    /** True when a single-item dialog layer (group editor / delete confirm / upscale confirm) is open. */
    val hasItemDialog: Boolean
        get() = groupEditTarget != null || deleteConfirmTarget != null || upscaleConfirmTargets != null
}

/** 列表页组织类弹层状态：布局、分组管理、分组新建与重命名。 */
@Stable
internal class DownloadsOrganizationState(
    val showLayoutSheetState: MutableState<Boolean>,
    val showGroupManagerState: MutableState<Boolean>,
    val showGroupCreatorState: MutableState<Boolean>,
    val renameGroupTargetState: MutableState<DownloadGroupSummary?>,
    val clearGroupTargetState: MutableState<DownloadGroupSummary?>,
) {
    var showLayoutSheet by showLayoutSheetState
    var showGroupManager by showGroupManagerState
    var showGroupCreator by showGroupCreatorState
    var renameGroupTarget by renameGroupTargetState
    var clearGroupTarget by clearGroupTargetState

    /** True when any of the organization bottom sheets (layout / group manager / creator / rename / clear) is open. */
    val hasOrganizationSheet: Boolean
        get() = showLayoutSheet || showGroupManager || showGroupCreator ||
            renameGroupTarget != null || clearGroupTarget != null
}

/** 批量弹层状态：批量分组、批量删除与保留置顶项。 */
@Stable
internal class DownloadsBatchState(
    val showBatchGroupSheetState: MutableState<Boolean>,
    val showBatchDeleteConfirmState: MutableState<Boolean>,
    val includePinnedInBatchDeleteState: MutableState<Boolean>,
) {
    var showBatchGroupSheet by showBatchGroupSheetState
    var showBatchDeleteConfirm by showBatchDeleteConfirmState
    var includePinnedInBatchDelete by includePinnedInBatchDeleteState

    /** True when a batch dialog (group editor / delete confirm) is open. */
    val hasBatchDialog: Boolean
        get() = showBatchGroupSheet || showBatchDeleteConfirm
}

/** 列表级状态：条目菜单、清理确认、置顶保留、布局与搜索展开。 */
@Stable
internal class DownloadsListState(
    val activeMenuTargetState: MutableState<DownloadItem?>,
    val showCleanCompletedConfirmState: MutableState<Boolean>,
    val includePinnedInCleanState: MutableState<Boolean>,
    val standaloneLayoutState: MutableState<LibraryCollectionLayout>,
    val searchExpandedState: MutableState<Boolean>,
) {
    var activeMenuTarget by activeMenuTargetState
    var showCleanCompletedConfirm by showCleanCompletedConfirmState
    var includePinnedInClean by includePinnedInCleanState
    var standaloneLayout by standaloneLayoutState
    var searchExpanded by searchExpandedState
}

@Stable
internal class DownloadsScreenControls(
    val itemDialogs: DownloadsItemDialogState,
    val organization: DownloadsOrganizationState,
    val batch: DownloadsBatchState,
    val list: DownloadsListState,
) {
    var activeMenuTarget by list.activeMenuTargetState
    var groupEditTarget by itemDialogs.groupEditTargetState
    var deleteConfirmTarget by itemDialogs.deleteConfirmTargetState
    var upscaleConfirmTargets by itemDialogs.upscaleConfirmTargetsState
    var showCleanCompletedConfirm by list.showCleanCompletedConfirmState
    var includePinnedInClean by list.includePinnedInCleanState
    var showBatchGroupSheet by batch.showBatchGroupSheetState
    var showBatchDeleteConfirm by batch.showBatchDeleteConfirmState
    var includePinnedInBatchDelete by batch.includePinnedInBatchDeleteState
    var showLayoutSheet by organization.showLayoutSheetState
    var showGroupManager by organization.showGroupManagerState
    var showGroupCreator by organization.showGroupCreatorState
    var renameGroupTarget by organization.renameGroupTargetState
    var clearGroupTarget by organization.clearGroupTargetState
    var standaloneLayout by list.standaloneLayoutState
    var searchExpanded by list.searchExpandedState

    /** True when any of the organization bottom sheets (layout / group manager / creator / rename / clear) is open. */
    val hasOrganizationSheet: Boolean
        get() = organization.hasOrganizationSheet

    /** True when a single-item dialog layer (group editor / delete confirm / upscale confirm) is open. */
    val hasItemDialog: Boolean
        get() = itemDialogs.hasItemDialog

    /** True when a batch dialog (group editor / delete confirm) is open. */
    val hasBatchDialog: Boolean
        get() = batch.hasBatchDialog
}

/** Top-level overlay layers owned by the downloads screen. At most one may be composed. */
internal enum class DownloadsOverlayLayer { ORGANIZATION, ITEM_MENU, METADATA, BATCH, ITEM_DIALOGS, CLEAN }

/**
 * Pure overlay arbitration for `DownloadsScreen`.
 *
 * Sub-sheets/dialogs opened from the item action sheet outrank the parent menu so a stale
 * menu flag can never stack a second bottom sheet or dialog over a newly opened overlay.
 */
internal fun resolveDownloadsOverlayLayer(
    showOrganization: Boolean,
    showItemMenu: Boolean,
    showMetadata: Boolean,
    showBatch: Boolean,
    showItemDialogs: Boolean,
    showClean: Boolean,
): DownloadsOverlayLayer? = when {
    showMetadata -> DownloadsOverlayLayer.METADATA
    showItemDialogs -> DownloadsOverlayLayer.ITEM_DIALOGS
    showItemMenu -> DownloadsOverlayLayer.ITEM_MENU
    showOrganization -> DownloadsOverlayLayer.ORGANIZATION
    showBatch -> DownloadsOverlayLayer.BATCH
    showClean -> DownloadsOverlayLayer.CLEAN
    else -> null
}

@Composable
internal fun rememberDownloadScreenControls(
    collectionLayout: LibraryCollectionLayout,
): DownloadsScreenControls {
    val activeMenuTargetState = remember { mutableStateOf<DownloadItem?>(null) }
    val groupEditTargetState = remember { mutableStateOf<DownloadItem?>(null) }
    val deleteConfirmTargetState = remember { mutableStateOf<DownloadItem?>(null) }
    val upscaleConfirmTargetsState = remember { mutableStateOf<List<DownloadItem>?>(null) }
    val showCleanCompletedConfirmState = rememberSaveable { mutableStateOf(false) }
    val includePinnedInCleanState = rememberSaveable { mutableStateOf(false) }
    val showBatchGroupSheetState = rememberSaveable { mutableStateOf(false) }
    val showBatchDeleteConfirmState = rememberSaveable { mutableStateOf(false) }
    val includePinnedInBatchDeleteState = rememberSaveable { mutableStateOf(false) }
    val showLayoutSheetState = rememberSaveable { mutableStateOf(false) }
    val showGroupManagerState = rememberSaveable { mutableStateOf(false) }
    val showGroupCreatorState = rememberSaveable { mutableStateOf(false) }
    val renameGroupTargetState = remember { mutableStateOf<DownloadGroupSummary?>(null) }
    val clearGroupTargetState = remember { mutableStateOf<DownloadGroupSummary?>(null) }
    val standaloneLayoutState = rememberSaveable(collectionLayout, saver = LibraryCollectionLayoutSaver) {
        mutableStateOf(collectionLayout)
    }
    val searchExpandedState = rememberSaveable { mutableStateOf(false) }
    return DownloadsScreenControls(
        itemDialogs = DownloadsItemDialogState(
            groupEditTargetState, deleteConfirmTargetState, upscaleConfirmTargetsState,
        ),
        organization = DownloadsOrganizationState(
            showLayoutSheetState, showGroupManagerState, showGroupCreatorState,
            renameGroupTargetState, clearGroupTargetState,
        ),
        batch = DownloadsBatchState(
            showBatchGroupSheetState, showBatchDeleteConfirmState, includePinnedInBatchDeleteState,
        ),
        list = DownloadsListState(
            activeMenuTargetState, showCleanCompletedConfirmState, includePinnedInCleanState,
            standaloneLayoutState, searchExpandedState,
        ),
    )
}
