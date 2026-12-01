package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.Shelf

@Stable
internal class ShelfEditorControls(
    name: MutableState<String>,
    note: MutableState<String>,
    isPinned: MutableState<Boolean>,
) {
    var name by name
    var note by note
    var isPinned by isPinned
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfEditorFields(
    isSystem: Boolean,
    trimmedName: String,
    controls: ShelfEditorControls,
) {
    RavenGroupedSection(title = "基本信息") {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LibraryTextInputField(
                value = controls.name,
                onValueChange = { if (!isSystem) controls.name = it.take(ShelfRepository.MAX_SHELF_NAME_LENGTH) },
                label = "片单名称",
                placeholder = "例如：周末精选、经典补番",
                enabled = !isSystem,
                supportingText = if (isSystem) {
                    "内置「稍后看」片单不可修改名称"
                } else {
                    "${trimmedName.length} / ${ShelfRepository.MAX_SHELF_NAME_LENGTH}"
                },
            )
            LibraryTextInputField(
                value = controls.note,
                onValueChange = { controls.note = it.take(ShelfRepository.MAX_SHELF_NOTE_LENGTH) },
                label = "备注（可选）",
                placeholder = "记录片单主题、观看顺序或收藏说明…",
                singleLine = false,
                minLines = 2,
                maxLines = 4,
                supportingText = "${controls.note.length} / ${ShelfRepository.MAX_SHELF_NOTE_LENGTH}",
            )
        }
        RavenGroupedDivider()
        LibraryMorphPinSwitchRow(
            title = "置顶片单",
            subtitle = "在鸦巢片单列表顶部优先显示",
            checked = controls.isPinned,
            onCheckedChange = { controls.isPinned = it },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfEditorActions(
    editingShelf: Shelf?,
    onSave: (name: String, note: String, isPinned: Boolean) -> Unit,
    onDismiss: () -> Unit,
    canSave: Boolean,
    trimmedName: String,
    controls: ShelfEditorControls,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RavenSecondaryButton(
            text = "取消",
            onClick = onDismiss,
            modifier = Modifier.weight(1f),
            variant = RavenSecondaryButtonVariant.Surface1,
            maxLines = 2,
        )

        RavenPrimaryButton(
            text = if (editingShelf == null) "创建片单" else "保存修改",
            onClick = {
                if (canSave) {
                    onSave(trimmedName, controls.note.trim(), controls.isPinned)
                    onDismiss()
                }
            },
            modifier = Modifier
                .weight(1f)
                .testTag("shelf_editor_save_button"),
            enabled = canSave,
            variant = RavenPrimaryButtonVariant.Cta,
            maxLines = 2,
        )
    }
}

/**
 * Single-screen Create / Edit Custom Shelf `RavenBottomSheet`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfEditorBottomSheet(
    editingShelf: Shelf?,
    onSave: (name: String, note: String, isPinned: Boolean) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val isSystem = editingShelf?.isSystem == true || editingShelf?.id == Shelf.WATCH_LATER_ID
    val nameState = rememberSaveable(editingShelf?.id) { mutableStateOf(editingShelf?.name.orEmpty()) }
    val noteState = rememberSaveable(editingShelf?.id) { mutableStateOf(editingShelf?.note.orEmpty()) }
    val isPinnedState = rememberSaveable(editingShelf?.id) { mutableStateOf(editingShelf?.isPinned ?: false) }
    val controls = ShelfEditorControls(nameState, noteState, isPinnedState)
    val trimmedName = controls.name.trim()
    val canSave = trimmedName.isNotEmpty() && trimmedName.length <= ShelfRepository.MAX_SHELF_NAME_LENGTH

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (editingShelf == null) "新建片单" else "编辑片单",
        subtitle = if (isSystem) "内置稍后看片单可编辑备注与置顶状态" else "支持备注说明与置顶排序",
        modifier = Modifier.testTag("shelf_editor_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ShelfEditorFields(isSystem, trimmedName, controls)

            if (onDelete != null && !isSystem) {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = "删除片单",
                        subtitle = "仅删除片单分组，不会删除已下载或收藏记录",
                        icon = RavenIcons.Outlined.DeleteOutline,
                        destructive = true,
                        onClick = onDelete,
                    )
                }
            }

            ShelfEditorActions(editingShelf, onSave, onDismiss, canSave, trimmedName, controls)
        }
    }
}
