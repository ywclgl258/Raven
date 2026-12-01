@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.feature.settings.SettingsNoticeBanner
import com.raven.app.feature.settings.SettingsPrimaryButton
import com.raven.app.feature.settings.SettingsSecondaryButton

@Composable
internal fun LanPullPreviewSheet(
    uiState: LanSyncUiState,
    onConfirmPullPreview: () -> Unit,
    onCancelPullPreview: () -> Unit,
    pullPreview: LanSyncPullPreviewUi,
) {
    RavenBottomSheet(
        onDismissRequest = { if (!uiState.isBusy) onCancelPullPreview() },
        title = "待确认的拉取快照",
        subtitle = "来自 ${pullPreview.peerDeviceName} (${pullPreview.peerEndpoint})",
        modifier = Modifier.testTag("lan_sync_pull_preview_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsNoticeBanner(
                title = "合并差异摘要",
                message = "${pullPreview.summary.toDisplayText()}\n${pullPreview.diffText}",
                icon = RavenIcons.Outlined.CheckCircle,
                tone = RavenStatusTone.ACCENT,
            )
            pullPreview.warnings.forEach { warning ->
                SettingsNoticeBanner(
                    message = warning,
                    tone = RavenStatusTone.WARNING,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsSecondaryButton(
                    text = "取消",
                    enabled = !uiState.isBusy,
                    onClick = onCancelPullPreview,
                    modifier = Modifier.weight(1f),
                )
                SettingsPrimaryButton(
                    text = if (uiState.isManualSyncing) "合并中…" else "确认合并到本机",
                    icon = RavenIcons.Outlined.CheckCircle,
                    loading = uiState.isManualSyncing,
                    enabled = !uiState.isBusy,
                    onClick = onConfirmPullPreview,
                    modifier = Modifier
                        .weight(1.6f)
                        .testTag("lan_sync_confirm_pull_button"),
                )
            }
        }
    }
}
