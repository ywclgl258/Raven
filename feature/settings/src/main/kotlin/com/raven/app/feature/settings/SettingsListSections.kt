package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun SettingsListContent.SubscriptionRows() {
    RavenGroupedSwitchRow(
        title = "后台检查订阅更新",
        subtitle = "联网时约每 12 小时检查标签、保存的搜索和追更作品",
        icon = RavenIcons.Outlined.Sync,
        checked = uiState.settings.backgroundSubscriptionSync,
        onCheckedChange = actions.sync.onToggleBackgroundSync,
        modifier = Modifier.testTag("settings_background_sync_switch"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    SeriesAutoCacheSettings(uiState.settings.seriesAutoCacheCount, actions.diagnostics.onSeriesCacheCount)
}

@Composable
internal fun SettingsListContent.NotificationRows() {
    RavenGroupedSwitchRow(
        title = "收件箱更新通知",
        subtitle = "后台发现新内容时发送摘要",
        icon = RavenIcons.Outlined.Notifications,
        checked = uiState.settings.updateNotificationsEnabled,
        onCheckedChange = actions.update.onToggleUpdateNotifications,
        modifier = Modifier.testTag("settings_update_notifications_switch"),
    )
    if (uiState.settings.updateNotificationsEnabled && actions.update.onOpenNotificationSettings != null) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "开启系统通知权限",
            icon = RavenIcons.Outlined.Notifications,
            showChevron = true,
            onClick = actions.update.onOpenNotificationSettings,
        )
    }
}

@Composable
internal fun SettingsListContent.BackupRow() {
    RavenGroupedRow(
        title = "加密备份与恢复",
        subtitle = stringResource(R.string.settings_backup_hint),
        icon = RavenIcons.Outlined.Backup,
        showChevron = true,
        onClick = navigator::openBackupRestore,
        modifier = Modifier.testTag("settings_backup_restore_row"),
    )
}

@Composable
internal fun SettingsListContent.SyncRows() {
    if (!uiState.isDecoySession) {
        RavenGroupedRow(
            title = "WebDAV 云同步",
            subtitle = if (uiState.settings.webDavAutoSync.hasConflict) "发现远端更新，需要确认合并" else "配置或查看加密同步状态",
            icon = RavenIcons.Outlined.Sync,
            showChevron = true,
            onClick = navigator::openWebDav,
        )
        RavenGroupedDivider(insetWithIcon = true)
    }
    RavenGroupedRow(
        title = "局域网多设备同步",
        subtitle = stringResource(R.string.settings_lan_sync_hint),
        icon = RavenIcons.Outlined.Devices,
        showChevron = true,
        onClick = navigator::openLanSync,
        modifier = Modifier.testTag("settings_lan_sync_row"),
    )
}
