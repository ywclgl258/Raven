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

@Stable
internal class DownloadsScreenControls(
    activeMenuTarget: MutableState<DownloadItem?>,
    groupEditTarget: MutableState<DownloadItem?>,
    deleteConfirmTarget: MutableState<DownloadItem?>,
    upscaleConfirmTargets: MutableState<List<DownloadItem>?>,
    showCleanCompletedConfirm: MutableState<Boolean>,
    includePinnedInClean: MutableState<Boolean>,
    showBatchGroupSheet: MutableState<Boolean>,
    showBatchDeleteConfirm: MutableState<Boolean>,
    includePinnedInBatchDelete: MutableState<Boolean>,
    showLayoutSheet: MutableState<Boolean>,
    showGroupManager: MutableState<Boolean>,
    showGroupCreator: MutableState<Boolean>,
    renameGroupTarget: MutableState<DownloadGroupSummary?>,
    clearGroupTarget: MutableState<DownloadGroupSummary?>,
    standaloneLayout: MutableState<LibraryCollectionLayout>,
    searchExpanded: MutableState<Boolean>,
) {
    var activeMenuTarget by activeMenuTarget
    var groupEditTarget by groupEditTarget
    var deleteConfirmTarget by deleteConfirmTarget
    var upscaleConfirmTargets by upscaleConfirmTargets
    var showCleanCompletedConfirm by showCleanCompletedConfirm
    var includePinnedInClean by includePinnedInClean
    var showBatchGroupSheet by showBatchGroupSheet
    var showBatchDeleteConfirm by showBatchDeleteConfirm
    var includePinnedInBatchDelete by includePinnedInBatchDelete
    var showLayoutSheet by showLayoutSheet
    var showGroupManager by showGroupManager
    var showGroupCreator by showGroupCreator
    var renameGroupTarget by renameGroupTarget
    var clearGroupTarget by clearGroupTarget
    var standaloneLayout by standaloneLayout
    var searchExpanded by searchExpanded

    /** True when any of the organization bottom sheets (layout / group manager / creator / rename / clear) is open. */
    val hasOrganizationSheet: Boolean
        get() = showLayoutSheet || showGroupManager || showGroupCreator ||
            renameGroupTarget != null || clearGroupTarget != null

    /** True when a single-item dialog layer (group editor / delete confirm / upscale confirm) is open. */
    val hasItemDialog: Boolean
        get() = groupEditTarget != null || deleteConfirmTarget != null || upscaleConfirmTargets != null

    /** True when a batch dialog (group editor / delete confirm) is open. */
    val hasBatchDialog: Boolean
        get() = showBatchGroupSheet || showBatchDeleteConfirm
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
    val controls = DownloadsScreenControls(
        activeMenuTargetState, groupEditTargetState, deleteConfirmTargetState, upscaleConfirmTargetsState,
        showCleanCompletedConfirmState, includePinnedInCleanState, showBatchGroupSheetState,
        showBatchDeleteConfirmState, includePinnedInBatchDeleteState, showLayoutSheetState,
        showGroupManagerState, showGroupCreatorState, renameGroupTargetState,
        clearGroupTargetState, standaloneLayoutState, searchExpandedState,
    )
    return controls
}
