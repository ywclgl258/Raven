package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.designsystem.state.nullableEnumStateSaver
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule

@Stable
internal class SmartShelfDraftControls(
    name: MutableState<String>,
    selectedRule: MutableState<SmartShelfRule>,
    selectedKind: MutableState<MediaKind?>,
    selectedSiteIdRaw: MutableState<String?>,
    isPinned: MutableState<Boolean>,
    useCombinedFilters: MutableState<Boolean>,
    filterSpec: MutableState<SmartShelfFilterSpec>,
) {
    var name by name
    var selectedRule by selectedRule
    var selectedKind by selectedKind
    var selectedSiteIdRaw by selectedSiteIdRaw
    var isPinned by isPinned
    var useCombinedFilters by useCombinedFilters
    var filterSpec by filterSpec
}

@Composable
internal fun smartShelfDraft(
    editingShelf: SmartShelf?,
    siteOptions: List<SiteFilterOption>,
    controls: SmartShelfDraftControls,
): Pair<String, SmartShelf> {
    val selectedSiteId = controls.selectedSiteIdRaw?.let(SiteId::of)
    val suggestedName = remember(controls.useCombinedFilters, controls.filterSpec, controls.selectedRule, controls.selectedKind, selectedSiteId, siteOptions) {
        if (controls.useCombinedFilters && !controls.filterSpec.isEmpty) {
            buildList {
                if (controls.filterSpec.includeTags.isNotEmpty()) add(controls.filterSpec.includeTags.first())
                if (controls.filterSpec.siteIds.size == 1) {
                    val onlyId = SiteId.of(controls.filterSpec.siteIds.first())
                    add(siteOptions.firstOrNull { it.siteId == onlyId }?.label ?: onlyId.value)
                }
                if (controls.filterSpec.offlineOnly) add("离线")
                when (controls.filterSpec.completedState) {
                    "COMPLETED" -> add("已完成")
                    "UNFINISHED" -> add("未完成")
                }
            }.joinToString(" · ").ifBlank { "组合智能片单" }
        } else {
            buildSuggestedSmartShelfName(
                rule = controls.selectedRule,
                mediaKind = controls.selectedKind,
                siteLabel = selectedSiteId?.let { id -> siteOptions.firstOrNull { it.siteId == id }?.label ?: id.value },
            )
        }
    }
    val effectiveName = controls.name.trim().ifBlank { suggestedName }

    val draft = SmartShelf(
        id = editingShelf?.id.orEmpty(),
        name = effectiveName,
        rule = controls.selectedRule,
        mediaKindFilter = controls.selectedKind.takeUnless { controls.useCombinedFilters },
        siteIdFilter = selectedSiteId.takeUnless { controls.useCombinedFilters },
        isPinned = controls.isPinned,
        filterSpec = if (controls.useCombinedFilters) {
            controls.filterSpec.copy(completedState = controls.filterSpec.completedState.ifBlank { "ANY" })
        } else SmartShelfFilterSpec(),
    )
    return suggestedName to draft
}

/**
 * Single-screen Create / Edit Smart Shelf `RavenBottomSheet` selecting rule (`UNFINISHED` /
 * `OFFLINE_UNSEEN` / `RECENT`), optional `mediaKindFilter`, optional `siteIdFilter`, pin toggle,
 * and name on one scrollable sheet.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SmartShelfEditorBottomSheet(
    editingShelf: SmartShelf?,
    siteOptions: List<SiteFilterOption>,
    onSave: (
        name: String,
        rule: SmartShelfRule,
        mediaKindFilter: MediaKind?,
        siteIdFilter: SiteId?,
        isPinned: Boolean,
        filterSpec: SmartShelfFilterSpec,
    ) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val nameState = rememberSaveable(editingShelf?.id) { mutableStateOf(editingShelf?.name.orEmpty()) }
    val selectedRuleState = rememberSaveable(editingShelf?.id, saver = enumStateSaver(SmartShelfRule.entries)) {
        mutableStateOf(editingShelf?.rule ?: SmartShelfRule.UNFINISHED)
    }
    val selectedKindState = rememberSaveable(editingShelf?.id, saver = nullableEnumStateSaver(MediaKind.entries)) {
        mutableStateOf(editingShelf?.mediaKindFilter)
    }
    val selectedSiteIdRawState = rememberSaveable(editingShelf?.id) {
        mutableStateOf(editingShelf?.siteIdFilter?.value)
    }
    val isPinnedState = rememberSaveable(editingShelf?.id) {
        mutableStateOf(editingShelf?.isPinned ?: false)
    }

    val useCombinedFiltersState = rememberSaveable(editingShelf?.id) {
        mutableStateOf(editingShelf == null || !editingShelf.filterSpec.isEmpty)
    }
    val filterSpecState = rememberSaveable(editingShelf?.id, stateSaver = SmartShelfFilterSpecSaver) {
        mutableStateOf(editingShelf?.filterSpec ?: SmartShelfFilterSpec())
    }
    val controls = SmartShelfDraftControls(
        nameState, selectedRuleState, selectedKindState, selectedSiteIdRawState, isPinnedState,
        useCombinedFiltersState, filterSpecState,
    )
    val (suggestedName, draft) = smartShelfDraft(editingShelf, siteOptions, controls)

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (editingShelf == null) "新建智能片单" else "编辑智能片单",
        subtitle = "根据规则实时聚合跨站内容，单页配置完成",
        modifier = Modifier.testTag("smart_shelf_editor_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SmartShelfNameFields(suggestedName, controls)
            SmartShelfEditorFilters(editingShelf, siteOptions, onDelete, controls.selectedSiteIdRaw?.let(SiteId::of), draft, controls)
            SmartShelfEditorActions(editingShelf, onSave, onDismiss, draft, draft.name, controls)
        }
    }
}
