package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.StorageLocation
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

internal fun LazyListScope.storageMigrationResults(colors: RavenExtendedColors, uiState: StorageMigrationUiState) {
    val screenTones = storageScreenTones(uiState)
    val errMsg = uiState.errorMessage
    if (!errMsg.isNullOrBlank()) {
        item(key = "storage_error_banner") {
            SettingsNoticeBanner(
                title = "迁移未完成",
                message = errMsg,
                icon = statusIconFor(RavenStatusTone.ERROR),
                tone = resolveStatusTone(RavenStatusTone.ERROR, screenTones),
            )
        }
    }

    val infoMsg = uiState.infoMessage
    if (!infoMsg.isNullOrBlank()) {
        item(key = "storage_info_banner") {
            SettingsNoticeBanner(
                title = "存储状态提示",
                message = infoMsg,
                icon = statusIconFor(RavenStatusTone.SUCCESS),
                tone = resolveStatusTone(RavenStatusTone.SUCCESS, screenTones),
            )
        }
    }

    val result = uiState.lastResult
    if (result != null) {
        item(key = "storage_result_report") {
            RavenGroupedSection(
                title = "迁移校验报告",
                footer = result.summary,
            ) {
                RavenGroupedRow(
                    title = if (result.videoCachesVerified) {
                        "已复制并通过 SHA-256 校验"
                    } else {
                        "已复制并通过 SHA-256 校验（图集与索引）"
                    },
                    value = "${result.copiedFiles} 个文件",
                    icon = RavenIcons.Outlined.Verified,
                    iconTint = colors.success,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "已跳过一致副本",
                    value = "${result.skippedFiles} 个文件",
                )
                RavenGroupedDivider()
                RavenGroupedRow(
                    title = "校验总数据量",
                    value = RavenFormatters.formatByteSize(result.totalBytes),
                )
            }
        }
    }
}

internal fun LazyListScope.storageSwitchActions(
    uiState: StorageMigrationUiState,
    activeLocation: StorageLocation,
    onRequestMigration: () -> Unit,
    onRequestSwitch: () -> Unit,
) {
    item(key = "storage_actions_section") {
        RavenGroupedSection(
            title = "迁移与切换操作",
            footer = "迁移过程会自动暂停活跃下载，逐文件计算 SHA-256 校验和；完成后原应用内文件保持不动，重启应用即生效。",
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (activeLocation == StorageLocation.PRIVATE) {
                    SettingsPrimaryButton(
                        text = if (uiState.isMigrating) "迁移进行中…" else "校验并迁移到公共目录",
                        icon = RavenIcons.AutoMirrored.DriveFileMove,
                        loading = uiState.isMigrating,
                        enabled = uiState.canStartMigrationToShared,
                        onClick = onRequestMigration,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("storage_start_migration_button"),
                    )
                } else {
                    SettingsSecondaryButton(
                        text = "切回应用内私有存储（下次重启生效）",
                        icon = RavenIcons.Outlined.RestartAlt,
                        enabled = uiState.canScheduleSwitchToPrivate,
                        onClick = onRequestSwitch,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("storage_switch_private_button"),
                    )
                }
            }
        }
    }
}
