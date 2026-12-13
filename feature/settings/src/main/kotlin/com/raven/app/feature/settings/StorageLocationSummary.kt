package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.media.storage.StorageStatus
import com.raven.app.core.model.StorageLocation

internal fun LazyListScope.storageLocationSummary(
    colors: RavenExtendedColors,
    uiState: StorageMigrationUiState,
    activeLocation: StorageLocation,
    pendingLocation: StorageLocation?,
    status: StorageStatus?,
) {
    item(key = "storage_hero_card") {
        val screenTones = storageScreenTones(uiState)
        val permissionTone = when {
            !uiState.sharedSupported -> RavenStatusTone.NEUTRAL
            status == null || !status.sharedPermissionGranted -> RavenStatusTone.WARNING
            status.sharedWritable -> RavenStatusTone.SUCCESS
            else -> RavenStatusTone.ERROR
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .ravenCardSurface()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (activeLocation == StorageLocation.SHARED) "当前使用公共目录" else "当前使用应用内目录",
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
            )

            Text(
                text = status?.activePath ?: uiState.privatePath,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RavenStatusPill(
                    text = when {
                        !uiState.sharedSupported -> "无外部存储卷"
                        status == null || !status.sharedPermissionGranted -> "公共目录未授权"
                        status.sharedWritable -> "公共目录可读写"
                        else -> "公共目录暂不可写"
                    },
                    tone = resolveStatusTone(permissionTone, screenTones),
                    icon = statusIconFor(permissionTone),
                )
                if (pendingLocation != null) {
                    RavenStatusPill(
                        text = "重启后切换至${if (pendingLocation == StorageLocation.SHARED) "公共目录" else "应用内"}",
                        tone = resolveStatusTone(RavenStatusTone.WARNING, screenTones),
                        icon = statusIconFor(RavenStatusTone.WARNING),
                    )
                }
            }
        }
    }
}

internal fun LazyListScope.storageLocationNotices(
    uiState: StorageMigrationUiState,
    onCancelPendingSwitch: () -> Unit,
    pendingLocation: StorageLocation?,
    status: StorageStatus?,
) {
    val screenTones = storageScreenTones(uiState)
    if (pendingLocation != null) {
        item(key = "storage_pending_notice") {
            SettingsNoticeBanner(
                title = "已预约冷启动切换",
                message = "目标存储位置（${if (pendingLocation == StorageLocation.SHARED) "公共目录" else "应用内存储"}）将在下次完全重启渡鸦 Raven 时自动生效。在重启前将暂时暂停新下载以保证索引一致。",
                icon = RavenIcons.Outlined.RestartAlt,
                tone = resolveStatusTone(RavenStatusTone.WARNING, screenTones),
                action = {
                    RavenTextButton(
                        text = "取消预约",
                        onClick = onCancelPendingSwitch,
                        enabled = uiState.canCancelPendingSwitch,
                        size = RavenButtonSize.Small,
                        tone = RavenTextButtonTone.Neutral,
                        modifier = Modifier.testTag("storage_cancel_pending_switch_button"),
                    )
                },
                modifier = Modifier.testTag("storage_pending_switch_notice"),
            )
        }
    }

    val note = status?.note
    if (!note.isNullOrBlank() && pendingLocation == null) {
        item(key = "storage_status_note") {
            SettingsNoticeBanner(
                message = note,
                icon = statusIconFor(RavenStatusTone.WARNING),
                tone = resolveStatusTone(RavenStatusTone.WARNING, screenTones),
            )
        }
    }

}
