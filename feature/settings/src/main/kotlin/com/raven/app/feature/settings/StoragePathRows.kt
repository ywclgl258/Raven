package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.StorageLocation
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.middleEllipsis
import com.raven.app.core.media.storage.StorageStatus

internal fun LazyListScope.storagePathsAndPermission(
    colors: RavenExtendedColors,
    uiState: StorageMigrationUiState,
    onGrantPermission: () -> Unit,
    activeLocation: StorageLocation,
    status: StorageStatus?,
) {
    val screenTones = storageScreenTones(uiState)
    item(key = "storage_paths_section") {
        RavenGroupedSection(
            title = "存储目录对比",
            footer = "公共目录自动写入 .nomedia 防止系统相册扫描，且卸载重装后可自动扫描恢复已下载作品。",
        ) {
            RavenGroupedRow(
                title = "应用内私有目录",
                subtitle = middleEllipsis(
                    uiState.privatePath.ifBlank { "应用沙盒 filesDir" },
                    RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS,
                ),
                icon = RavenIcons.Outlined.Folder,
                trailingContent = if (activeLocation == StorageLocation.PRIVATE) {
                    { RavenStatusPill(text = "使用中", tone = RavenStatusTone.ACCENT) }
                } else {
                    null
                },
                modifier = Modifier.testTag("storage_private_path_row"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "公共共享目录",
                subtitle = middleEllipsis(
                    status?.sharedPath ?: "设备未暴露外部共享目录",
                    RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS,
                ),
                icon = RavenIcons.Outlined.FolderShared,
                trailingContent = {
                    val permissionTone = when {
                        activeLocation == StorageLocation.SHARED -> RavenStatusTone.SUCCESS
                        status?.sharedPermissionGranted == true -> RavenStatusTone.SUCCESS
                        else -> RavenStatusTone.WARNING
                    }
                    RavenStatusPill(
                        text = when {
                            activeLocation == StorageLocation.SHARED -> "使用中"
                            status?.sharedPermissionGranted == true -> "已授权"
                            else -> "未授权"
                        },
                        tone = resolveStatusTone(permissionTone, screenTones),
                        icon = statusIconFor(permissionTone),
                    )
                },
                modifier = Modifier.testTag("storage_shared_path_row"),
            )
        }
    }

    // Permission CTA Card
    if (uiState.canGrantSharedPermission) {
        item(key = "storage_permission_cta") {
            RavenGroupedSection(
                title = "使用公共目录所需的权限",
                footer = "Android 11+ 需要“所有文件访问权限”才能在 /storage/emulated/0/Raven 读写离线视频与漫画目录。",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "仅在使用公共目录时需要授权。返回后会自动检查权限。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary,
                    )
                    SettingsPrimaryButton(
                        text = "前往系统设置授权",
                        icon = RavenIcons.Outlined.AdminPanelSettings,
                        onClick = onGrantPermission,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("storage_grant_permission_button"),
                    )
                }
            }
        }
    }
}
