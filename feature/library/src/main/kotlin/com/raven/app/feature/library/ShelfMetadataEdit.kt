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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.Shelf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfMetadataActions(
    onSave: (name: String, note: String, isPinned: Boolean, coverKey: String?, clearCover: Boolean) -> Unit,
    onDismiss: () -> Unit,
    canSave: Boolean,
    name: String,
    note: String,
    isPinned: Boolean,
    selectedCoverKey: String?,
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
            text = "保存",
            onClick = {
                if (canSave) {
                    onSave(
                        name.trim(),
                        note.trim(),
                        isPinned,
                        selectedCoverKey,
                        selectedCoverKey == null,
                    )
                    onDismiss()
                }
            },
            modifier = Modifier.weight(1f),
            enabled = canSave,
            variant = RavenPrimaryButtonVariant.Cta,
            maxLines = 2,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfMetadataFields(
    name: String,
    note: String,
    isPinned: Boolean,
    isSystem: Boolean,
    onNameChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onPinChange: (Boolean) -> Unit,
) {
    RavenGroupedSection(title = "基本信息") {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LibraryTextInputField(
                value = name,
                onValueChange = { if (!isSystem) onNameChange(it.take(ShelfRepository.MAX_SHELF_NAME_LENGTH)) },
                label = "片单名称",
                placeholder = "输入片单名称",
                enabled = !isSystem,
            )
            LibraryTextInputField(
                value = note,
                onValueChange = { onNoteChange(it.take(ShelfRepository.MAX_SHELF_NOTE_LENGTH)) },
                label = "备注说明",
                placeholder = "可选备注…",
                singleLine = false,
                minLines = 2,
                maxLines = 4,
            )
        }
        RavenGroupedDivider()
        RavenGroupedSwitchRow(
            title = "置顶片单",
            icon = if (isPinned) RavenIcons.Filled.PushPin else RavenIcons.Outlined.PushPin,
            checked = isPinned,
            onCheckedChange = { onPinChange(it) },
        )
    }
}

/**
 * Single-screen Shelf Metadata Edit Sheet with custom cover selection.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfMetadataEditBottomSheet(
    shelf: Shelf,
    entries: List<ShelfEntryUi>,
    onSave: (name: String, note: String, isPinned: Boolean, coverKey: String?, clearCover: Boolean) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val isSystem = shelf.isSystem || shelf.id == Shelf.WATCH_LATER_ID
    var name by rememberSaveable(shelf.id) { mutableStateOf(shelf.name) }
    var note by rememberSaveable(shelf.id) { mutableStateOf(shelf.note) }
    var isPinned by rememberSaveable(shelf.id) { mutableStateOf(shelf.isPinned) }
    var selectedCoverKey by rememberSaveable(shelf.id) { mutableStateOf(shelf.coverCompositeKey) }

    val coverCandidates = remember(entries) {
        entries.filter { it.coverUrl.isNotBlank() }
    }
    val canSave = name.trim().isNotEmpty()

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "编辑片单设置",
        subtitle = if (isSystem) "内置稍后看支持备注、置顶与自定义封面" else "自定义名称、备注、置顶与封面",
        modifier = Modifier.testTag("shelf_metadata_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ShelfMetadataFields(
                name, note, isPinned, isSystem, { name = it }, { note = it }, { isPinned = it },
            )

            if (coverCandidates.isNotEmpty()) {
                ShelfCoverPicker(
                    candidates = coverCandidates,
                    selectedCoverKey = selectedCoverKey,
                    onSelect = { selectedCoverKey = it },
                )
            }

            if (onDelete != null) {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = "删除片单",
                        icon = RavenIcons.Outlined.DeleteOutline,
                        destructive = true,
                        onClick = onDelete,
                    )
                }
            }

            ShelfMetadataActions(onSave, onDismiss, canSave, name, note, isPinned, selectedCoverKey)
        }
    }
}
