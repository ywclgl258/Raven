package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.DownloadItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadGroupItems(
    items: List<DownloadItem>,
    siteLabels: Map<com.raven.app.core.model.SiteId, String>,
    selectedIds: Set<String>,
    onChange: (Set<String>) -> Unit,
) {
    val colors = LocalRavenColors.current
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape),
    ) {
        itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
            val selected = item.id in selectedIds
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = selected,
                        role = Role.Checkbox,
                        onValueChange = { checked ->
                            onChange(if (checked) selectedIds + item.id else selectedIds - item.id)
                        },
                    )
                    .testTag("create_group_item_${item.id}"),
            ) {
                LibraryMorphGroupedRow(
                    title = item.title,
                    subtitle = listOf(
                        siteLabels[item.siteId] ?: item.siteId.value,
                        item.groupName.ifBlank { "未分组" },
                    ).joinToString(" · "),
                    glyph = if (selected) RavenMorphIcons.CheckBoxChecked else RavenMorphIcons.CheckBoxEmpty,
                    iconTint = if (selected) colors.crimson else colors.inkSecondary,
                    springPreset = MorphSpringPreset.BOUNCY,
                    burstTrigger = selected,
                )
            }
            if (index < items.lastIndex) RavenGroupedDivider(insetWithIcon = true)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadGroupCreateSheet(
    items: List<DownloadItem>,
    siteLabels: Map<com.raven.app.core.model.SiteId, String>,
    onSave: (String, Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    var name by rememberSaveable { mutableStateOf("") }
    var selectedIds by rememberSaveable { mutableStateOf(setOf<String>()) }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "新建下载分组",
        subtitle = "填写名称，并选择至少一个要归入的下载项",
        modifier = Modifier.testTag("downloads_create_group_sheet"),
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LibraryTextInputField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = "分组名称",
                placeholder = "例如：长途离线、周末合集",
            )
            Text(
                text = "选择下载项 · 已选 ${selectedIds.size}",
                style = MaterialTheme.typography.labelLarge.tabular(),
                color = colors.inkPrimary,
            )
            DownloadGroupItems(items, siteLabels, selectedIds, { selectedIds = it })
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RavenSecondaryButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                )
                RavenPrimaryButton(
                    text = "创建并归类",
                    onClick = {
                        onSave(name, selectedIds)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f).testTag("confirm_create_group"),
                    enabled = name.trim().isNotEmpty() && selectedIds.isNotEmpty(),
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadGroupRenameSheet(
    group: DownloadGroupSummary,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable(group.name) { mutableStateOf(group.name) }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "重命名分组",
        subtitle = "若输入已有名称，两个分组的下载项会合并",
        modifier = Modifier.testTag("downloads_rename_group_sheet"),
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LibraryTextInputField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = "分组名称",
                placeholder = "输入分组名称",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RavenSecondaryButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                )
                RavenPrimaryButton(
                    text = "保存",
                    onClick = {
                        onSave(name)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f).testTag("confirm_rename_group"),
                    enabled = name.trim().isNotEmpty() && name.trim() != group.name,
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}
