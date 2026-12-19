package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS
import com.raven.app.core.designsystem.theme.middleEllipsis

private val retentionOptions = listOf(0, 3, 5, 10, 20)

@Composable
internal fun OfflineRetentionRows(
    uiState: SettingsUiState,
    onToggleDownloadUnmeteredOnly: (Boolean) -> Unit,
    onSelectOfflineCleanup: (OfflineAutoCleanupPolicy) -> Unit,
    onSelectSeriesRetentionMaxChapters: (Int) -> Unit,
    onToggleAutoDeleteReadChapters: (Boolean) -> Unit,
) {
    RavenGroupedSwitchRow(
        title = "仅非计费网络下载",
        subtitle = if (uiState.isMeteredNetwork && uiState.settings.downloadUnmeteredOnly) {
            stringResource(R.string.settings_metered)
        } else {
            "使用移动数据等计费网络时自动暂停后台下载"
        },
        icon = RavenIcons.Outlined.Wifi,
        checked = uiState.settings.downloadUnmeteredOnly,
        onCheckedChange = onToggleDownloadUnmeteredOnly,
        modifier = Modifier.testTag("settings_download_unmetered"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "读完后自动清理离线文件",
        subtitle = "收藏、置顶片单、私密空间和标记保留的下载始终保留。",
    )
    RavenFilterChipRow(
        items = OfflineAutoCleanupPolicy.entries,
        selectedItem = uiState.settings.offlineCleanup,
        labelProvider = { if (it.days == 0) "关闭" else "${it.days} 天" },
        onItemSelected = onSelectOfflineCleanup,
        keyProvider = { it.name },
    )
    Spacer(modifier = Modifier.height(6.dp))
    RavenGroupedDivider()
    RavenGroupedRow(
        title = "每连载仅保留最新 N 话",
        subtitle = "超出最新 N 话的已下载旧话自动清理，始终跳过标记保留项",
        modifier = Modifier.testTag("settings_series_retention_row"),
    )
    RavenFilterChipRow(
        items = retentionOptions,
        selectedItem = uiState.settings.seriesRetentionMaxChapters,
        labelProvider = { if (it == 0) "不限" else "最新 $it 话" },
        onItemSelected = onSelectSeriesRetentionMaxChapters,
        keyProvider = { "retention_$it" },
    )
    Spacer(modifier = Modifier.height(6.dp))
    RavenGroupedDivider()
    RavenGroupedSwitchRow(
        title = "已读章节自动清理",
        subtitle = "连载单话读完后自动释放离线副本，始终跳过标记保留项",
        icon = RavenIcons.Outlined.AutoDelete,
        checked = uiState.settings.autoDeleteReadChapters,
        onCheckedChange = onToggleAutoDeleteReadChapters,
        modifier = Modifier.testTag("settings_auto_delete_read_chapters_switch"),
    )
}

@Composable
internal fun StorageToolRows(
    uiState: SettingsUiState,
    onOpenStorageMigration: () -> Unit,
    onOpenStorageHealth: () -> Unit,
    onOpenDuplicateScanner: () -> Unit,
) {
    RavenGroupedRow(
        title = "存储位置管理",
        subtitle = middleEllipsis(
            uiState.storageStatus?.note?.ifBlank { uiState.storageStatus.activePath }
                ?: "查看应用内与公共目录路径并执行校验迁移",
            RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS,
        ),
        icon = RavenIcons.Outlined.Folder,
        showChevron = true,
        onClick = onOpenStorageMigration,
        modifier = Modifier.testTag("settings_storage_migration_row"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "存储空间体检",
        subtitle = "查看下载、本地导入、缓存和日志的磁盘占用",
        icon = RavenIcons.Outlined.Folder,
        showChevron = true,
        onClick = onOpenStorageHealth,
        modifier = Modifier.testTag("settings_storage_health_row"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "重复漫画检查",
        subtitle = "按页数与逐页 SHA-256 精确识别已下载和本地导入的重复整本",
        icon = RavenIcons.Outlined.FileCopy,
        showChevron = true,
        onClick = onOpenDuplicateScanner,
        modifier = Modifier.testTag("settings_duplicate_scanner_row"),
    )
}
