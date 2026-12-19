package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.security.BackupFormat
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.middleEllipsis
import com.raven.app.core.designsystem.theme.ravenCardSurface

@Composable
internal fun WebDavPreviewCard(
    uiState: BackupRestoreUiState,
    webDavActions: WebDavBackupActions,
    colors: RavenExtendedColors,
    davPreview: WebDavPullPreviewState,
) {
    val formatTone = if (davPreview.format == BackupFormat.LEGACY_R34V_V1) {
        RavenStatusTone.WARNING
    } else {
        RavenStatusTone.SUCCESS
    }
    val badgeTone = resolveStatusTone(formatTone, webDavScreenTones(uiState))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ravenCardSurface()
            .padding(16.dp)
            .testTag("webdav_preview_card"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WebDavPreviewHeader(davPreview, formatBadgeLabel(davPreview.format), formatTone, badgeTone, colors)

        BackupSummaryCounts(davPreview.summary)

        BackupPreviewWarnings(davPreview.warnings)

        WebDavPreviewActions(uiState, webDavActions)
    }
}

@Composable
private fun WebDavPreviewHeader(
    davPreview: WebDavPullPreviewState,
    badgeLabel: String,
    formatTone: RavenStatusTone,
    badgeTone: RavenStatusTone,
    colors: RavenExtendedColors,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "云端备份校验通过 · 待确认合并",
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
            )
            Text(
                text = "来源：" +
                    middleEllipsis("${davPreview.endpointLabel}${davPreview.remoteFileName}", 48) +
                    " · 下载于 ${SettingsFormatters.formatTimestamp(davPreview.downloadedAtMs)}",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
            )
            Text(
                text = "备份导出时间：${SettingsFormatters.formatTimestamp(davPreview.summary.exportedAt)} · ${RavenFormatters.formatByteSize(davPreview.downloadedBytes.toLong())}",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
            )
        }
        RavenStatusPill(
            text = badgeLabel,
            tone = badgeTone,
            icon = statusIconFor(formatTone),
        )
    }
}

@Composable
private fun WebDavPreviewActions(
    uiState: BackupRestoreUiState,
    webDavActions: WebDavBackupActions,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsSecondaryButton(
            text = "取消恢复",
            enabled = !uiState.isWebDavBusy,
            onClick = webDavActions.onCancelWebDavPreview,
            modifier = Modifier
                .weight(1f)
                .testTag("webdav_preview_cancel_button"),
        )
        SettingsPrimaryButton(
            text = if (uiState.isWebDavBusy) "正在原子合并…" else "确认合并恢复",
            icon = RavenIcons.Outlined.Restore,
            loading = uiState.isWebDavBusy,
            enabled = !uiState.isWebDavBusy,
            onClick = webDavActions.onConfirmWebDavRestore,
            modifier = Modifier
                .weight(1f)
                .testTag("webdav_preview_confirm_button"),
        )
    }
}
