package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.security.BackupFormat
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.ravenCardSurface

@Composable
internal fun ImportPreviewCard(
    uiState: BackupRestoreUiState,
    importActions: BackupImportActions,
    colors: RavenExtendedColors,
    preview: ImportPreviewState,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ravenCardSurface()
            .padding(16.dp)
            .testTag("backup_import_preview_card"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "备份校验通过 · 待确认合并",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                )
                Text(
                    text = "导出时间：${SettingsFormatters.formatTimestamp(preview.summary.exportedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
            RavenStatusPill(
                text = formatBadgeLabel(preview.format),
                tone = if (preview.format == BackupFormat.LEGACY_R34V_V1) {
                    RavenStatusTone.WARNING
                } else {
                    RavenStatusTone.SUCCESS
                },
            )
        }

        BackupSummaryCounts(preview.summary)

        BackupPreviewWarnings(preview.warnings)

        BackupImportPreviewActions(uiState = uiState, importActions = importActions)
    }
}

@Composable
private fun BackupImportPreviewActions(
    uiState: BackupRestoreUiState,
    importActions: BackupImportActions,
) {
    val largeFont = LocalDensity.current.fontScale >= 1.3f
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stackVertically = largeFont || maxWidth < 340.dp
        if (stackVertically) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsPrimaryButton(
                    text = if (uiState.isRestoring) "正在原子合并…" else "确认合并恢复",
                    icon = RavenIcons.Outlined.Restore,
                    loading = uiState.isRestoring,
                    onClick = importActions.onConfirmRestore,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_import_confirm_button"),
                )
                SettingsSecondaryButton(
                    text = "取消导入",
                    enabled = !uiState.isRestoring,
                    onClick = importActions.onCancelImport,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_import_cancel_button"),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsSecondaryButton(
                    text = "取消导入",
                    enabled = !uiState.isRestoring,
                    onClick = importActions.onCancelImport,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("backup_import_cancel_button"),
                )
                SettingsPrimaryButton(
                    text = if (uiState.isRestoring) "正在原子合并…" else "确认合并恢复",
                    icon = RavenIcons.Outlined.Restore,
                    loading = uiState.isRestoring,
                    onClick = importActions.onConfirmRestore,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("backup_import_confirm_button"),
                )
            }
        }
    }
}
