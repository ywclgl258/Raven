package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCheckbox
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadBatchDialogs(
    viewModel: DownloadsViewModel,
    uiState: DownloadsUiState,
    controls: DownloadsScreenControls,
) {
    if (controls.showBatchGroupSheet) {
        DownloadBatchGroupEditorSheet(
            selectedCount = uiState.selectedIds.size,
            existingGroups = uiState.availableGroups,
            onSave = viewModel::batchSetGroup,
            onDismiss = { controls.showBatchGroupSheet = false },
        )
    }

    if (controls.showBatchDeleteConfirm) {
        val selected = uiState.items.filter { it.id in uiState.selectedIds }
        val pinnedCount = selected.count { it.pinnedKeep }
        val deletableCount = if (controls.includePinnedInBatchDelete) selected.size else (selected.size - pinnedCount)
        RavenConfirmDialog(
            onDismissRequest = { controls.showBatchDeleteConfirm = false },
            title = "删除选中的下载？",
            message = buildString {
                if (pinnedCount > 0 && !controls.includePinnedInBatchDelete) {
                    append("将删除 $deletableCount 项下载及本地缓存文件，已跳过 $pinnedCount 项标记保留的下载。")
                } else {
                    append("将删除 $deletableCount 项下载记录及其对应的本地缓存文件。")
                }
            },
            confirmLabel = "确认删除 ($deletableCount)",
            destructive = true,
            confirmEnabled = deletableCount > 0,
            onConfirm = {
                controls.showBatchDeleteConfirm = false
                viewModel.batchDeleteSelected(includePinned = controls.includePinnedInBatchDelete)
            },
            extraContent = if (pinnedCount > 0) {
                {
                    IncludePinnedToggleRow(
                        checked = controls.includePinnedInBatchDelete,
                        pinnedCount = pinnedCount,
                        onToggle = { controls.includePinnedInBatchDelete = !controls.includePinnedInBatchDelete },
                    )
                }
            } else {
                null
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadCleanDialog(
    viewModel: DownloadsViewModel,
    uiState: DownloadsUiState,
    controls: DownloadsScreenControls,
) {
    if (controls.showCleanCompletedConfirm) {
        val scopeName = uiState.siteFilter?.let { uiState.siteLabels[it] ?: it.value }
        val targetCount = if (controls.includePinnedInClean) uiState.completedCount else uiState.cleanableCompletedCount
        val targetBytes = if (controls.includePinnedInClean) uiState.totalCompletedBytes else uiState.cleanableCompletedBytes
        RavenConfirmDialog(
            onDismissRequest = { controls.showCleanCompletedConfirm = false },
            title = if (targetCount > 0) "清理 $targetCount 个已完成下载？" else "已标记保留全部已完成下载",
            message = buildString {
                if (targetCount > 0) {
                    append("将删除")
                    append(scopeName?.let { "「$it」" } ?: "全部站点")
                    append("的 $targetCount 个已完成下载记录及其本地缓存文件，预计释放 ")
                    append(RavenFormatters.formatByteSize(targetBytes))
                    append("。")
                }
                if (uiState.pinnedCompletedCount > 0 && !controls.includePinnedInClean) {
                    append("已跳过 ${uiState.pinnedCompletedCount} 项标记保留的下载。")
                }
                append("进行中、已暂停与需处理的任务不受影响。")
            },
            confirmLabel = if (targetCount > 0) "清理已完成 ($targetCount)" else "无可清理项",
            destructive = true,
            confirmEnabled = targetCount > 0,
            onConfirm = {
                controls.showCleanCompletedConfirm = false
                viewModel.deleteCompletedDownloads(includePinned = controls.includePinnedInClean)
            },
            extraContent = if (uiState.pinnedCompletedCount > 0) {
                {
                    IncludePinnedToggleRow(
                        checked = controls.includePinnedInClean,
                        pinnedCount = uiState.pinnedCompletedCount,
                        onToggle = { controls.includePinnedInClean = !controls.includePinnedInClean },
                    )
                }
            } else {
                null
            },
        )
    }
}

@Composable
internal fun IncludePinnedToggleRow(
    checked: Boolean,
    pinnedCount: Int,
    onToggle: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Checkbox) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onToggle()
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenCheckbox(
            checked = checked,
            onCheckedChange = null,
        )
        Text(
            text = "同时清理已标记保留的下载（$pinnedCount 项）",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}
