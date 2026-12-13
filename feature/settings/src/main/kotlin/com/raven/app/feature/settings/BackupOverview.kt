@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors

internal fun LazyListScope.backupOverview(
    uiState: BackupRestoreUiState,
    navigator: SettingsNavigator,
    onSelectTab: (BackupRestoreTab) -> Unit,
) {
    item(key = "backup_mode_tabs") {
        RavenSegmentedTabs(
            items = BackupRestoreTab.entries,
            selectedItem = uiState.activeTab,
            labelProvider = { tab ->
                when (tab) {
                    BackupRestoreTab.EXPORT -> "加密导出"
                    BackupRestoreTab.IMPORT -> "导入恢复"
                    BackupRestoreTab.WEBDAV -> "WebDAV 云同步"
                }
            },
            onItemSelected = onSelectTab,
            itemModifier = { Modifier.testTag("backup_tab_${it.name.lowercase()}") },
        )
    }

    item(key = "backup_crypto_notice") {
        SettingsNoticeBanner(
            title = "备份内容与隐私",
            message = "收藏、历史、片单、书签、订阅、屏蔽词和可迁移偏好会加密保存。备份不含登录凭据、密钥和媒体文件。",
            icon = RavenIcons.Outlined.Shield,
            tone = RavenStatusTone.NEUTRAL,
        )
    }

    item(key = "backup_lan_sync_shortcut") {
        RavenGroupedSection {
            RavenGroupedRow(
                title = "局域网同步",
                subtitle = "同一 Wi-Fi 下直接加密同步，无需导出文件",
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
        subtitle = "兼容旧版 Raven 和 R34V 备份",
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
            .imePadding()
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
