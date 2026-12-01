package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.model.TimeBookmark

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlayerBookmarkEditorSheet(
    editing: TimeBookmark?,
    positionMs: Long,
    endPositionMs: Long?,
    existingGroups: List<String>,
    onDismiss: () -> Unit,
    onSave: (label: String, groupName: String) -> Unit,
) {
    var label by remember(editing?.id, positionMs) { mutableStateOf(editing?.label.orEmpty()) }
    var groupName by remember(editing?.id, positionMs) { mutableStateOf(editing?.groupName.orEmpty()) }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (endPositionMs == null) {
            if (editing == null) "添加时间书签" else "编辑时间书签"
        } else {
            if (editing == null) "添加片段书签" else "编辑片段书签"
        },
        subtitle = formatBookmarkPosition(positionMs, endPositionMs),
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_BOOKMARK_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("书签备注（可选）") },
                placeholder = { Text("例如：精彩片段、高能节点") },
                singleLine = false,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )

            RavenTextField(
                value = groupName,
                onValueChange = { groupName = it },
                label = { Text("分组名称（可选）") },
                placeholder = { Text("例如：章节、名场面") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (existingGroups.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    existingGroups.forEach { group ->
                        RavenFilterChip(
                            label = group,
                            selected = groupName.equals(group, ignoreCase = true),
                            onClick = { groupName = group },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            RavenPrimaryButton(
                text = "保存时间书签",
                onClick = { onSave(label, groupName) },
                modifier = Modifier.fillMaxWidth(),
                variant = RavenPrimaryButtonVariant.Cta,
                contentPadding = PaddingValues(vertical = 13.dp),
            )
        }
    }
}
