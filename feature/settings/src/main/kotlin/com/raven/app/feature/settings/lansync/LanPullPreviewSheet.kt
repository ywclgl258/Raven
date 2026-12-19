@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings.lansync

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenSheetCancelAction
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.feature.settings.SettingsNoticeBanner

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
        leadingAction = { RavenSheetCancelAction(onClick = onCancelPullPreview, enabled = !uiState.isBusy) },
        trailingAction = {
            RavenSheetDoneAction(
                text = if (uiState.isManualSyncing) "合并中…" else "确认合并到本机",
                onClick = onConfirmPullPreview,
                loading = uiState.isManualSyncing,
                enabled = !uiState.isBusy,
                modifier = Modifier.testTag("lan_sync_confirm_pull_button"),
            )
        },
        modifier = Modifier.testTag("lan_sync_pull_preview_sheet"),
    ) {
        RavenSheetContentColumn {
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
        }
    }
}
