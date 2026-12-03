package com.raven.app.feature.library

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.model.DownloadItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadGroupEditorSheet(
    item: DownloadItem,
    existingGroups: List<String>,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var groupName by rememberSaveable(item.id) { mutableStateOf(item.groupName) }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "设置下载分组",
        subtitle = item.title,
        modifier = Modifier.testTag("download_group_sheet"),
    ) {
        DownloadGroupAssignmentContent(groupName, { groupName = it }, existingGroups, "保存分组", onSave, onDismiss)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadBatchGroupEditorSheet(
    selectedCount: Int,
    existingGroups: List<String>,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var groupName by rememberSaveable { mutableStateOf("") }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "批量设置分组",
        subtitle = "将已选 $selectedCount 项归入同一分组，留空则清除分组",
        modifier = Modifier.testTag("download_batch_group_sheet"),
    ) {
        DownloadGroupAssignmentContent(groupName, { groupName = it }, existingGroups, "应用分组", onSave, onDismiss)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadGroupAssignmentContent(
    groupName: String,
    onGroupNameChange: (String) -> Unit,
    existingGroups: List<String>,
    confirmLabel: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LibraryTextInputField(
            value = groupName,
            onValueChange = { onGroupNameChange(it.take(40)) },
            placeholder = "留空则清除分组，例如：长途离线、合集",
        )
        if (existingGroups.isNotEmpty()) {
            val selectedName = groupName.trim()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                existingGroups.forEach { existing ->
                    RavenFilterChip(
                        label = existing,
                        selected = selectedName == existing,
                        onClick = { onGroupNameChange(existing) },
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RavenSecondaryButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                maxLines = 2,
            )
            RavenPrimaryButton(
                text = confirmLabel,
                onClick = {
                    onSave(groupName.trim())
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
                variant = RavenPrimaryButtonVariant.Cta,
                maxLines = 2,
            )
        }
    }
}
