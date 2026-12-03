@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import androidx.compose.foundation.lazy.LazyListScope

internal fun LazyListScope.backupOverview(
    uiState: BackupRestoreUiState,
    navigator: SettingsNavigator,
    onSelectTab: (BackupRestoreTab) -> Unit,
) {
    item(key = "backup_mode_tabs") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            RavenFilterChip(
                label = "导出加密备份",
                selected = uiState.activeTab == BackupRestoreTab.EXPORT,
                leadingIcon = RavenIcons.Outlined.FileUpload,
                onClick = { onSelectTab(BackupRestoreTab.EXPORT) },
                modifier = Modifier.testTag("backup_tab_export"),
            )
            RavenFilterChip(
                label = "导入与恢复",
                selected = uiState.activeTab == BackupRestoreTab.IMPORT,
                leadingIcon = RavenIcons.Outlined.Restore,
                onClick = { onSelectTab(BackupRestoreTab.IMPORT) },
                modifier = Modifier.testTag("backup_tab_import"),
            )
            RavenFilterChip(
                label = "WebDAV 云同步",
                selected = uiState.activeTab == BackupRestoreTab.WEBDAV,
                leadingIcon = RavenIcons.Outlined.CloudSync,
                onClick = { onSelectTab(BackupRestoreTab.WEBDAV) },
                modifier = Modifier.testTag("backup_tab_webdav"),
            )
        }
    }

    item(key = "backup_crypto_notice") {
        SettingsNoticeBanner(
            title = "端到端离线加密保障",
            message = "采用 PBKDF2-HMAC-SHA1 (600,000 次迭代) + AES-256-GCM 认证加密。导出内容仅含收藏、历史、片单、书签、订阅、屏蔽词及便携偏好，绝不包含登录 Cookie、Bearer 令牌、密钥或媒体文件。",
            icon = RavenIcons.Outlined.Shield,
            tone = RavenStatusTone.NEUTRAL,
        )
    }

    item(key = "backup_lan_sync_shortcut") {
        RavenGroupedSection(title = "免导出快传") {
            RavenGroupedRow(
                title = "局域网多设备自动发现同步",
                subtitle = "同一 Wi-Fi 下自动发现附近设备并端到端加密合并",
                icon = RavenIcons.Outlined.Devices,
                showChevron = true,
                onClick = navigator::openLanSync,
                modifier = Modifier.testTag("backup_lan_sync_shortcut_row"),
            )
        }
    }
}

@Composable
internal fun BackupTopBar(navigator: SettingsNavigator, colors: RavenExtendedColors) {
    RavenTopBar(
        title = "加密备份与恢复",
        subtitle = "RVNBK02 原生 · 支持旧版 Raven 和 R34V 备份",
        navigationIcon = {
            RavenIconButton(
                onClick = navigator::navigateBack,
                modifier = Modifier.testTag("backup_restore_back_button"),
                contentDescription = "返回",
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
    )
}

@Composable
internal fun BackupRestoreLayout(
    uiState: BackupRestoreUiState,
    navigator: SettingsNavigator,
    onSelectTab: (BackupRestoreTab) -> Unit,
    modifier: Modifier,
    exportActions: BackupExportActions,
    importActions: BackupImportActions,
    webDavActions: WebDavBackupActions,
    form: BackupFormState,
    colors: RavenExtendedColors,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("backup_restore_screen"),
    ) {
        BackupTopBar(navigator, colors)

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            backupOverview(uiState, navigator, onSelectTab)

            when (uiState.activeTab) {
                BackupRestoreTab.EXPORT -> {
                    exportBackup(uiState, exportActions, form)
                }

                BackupRestoreTab.IMPORT -> {
                    importBackup(uiState, importActions, form, colors)
                }

                BackupRestoreTab.WEBDAV -> {
                    webDavBackup(uiState, webDavActions, form, colors)
                }
            }
        }
    }
}
