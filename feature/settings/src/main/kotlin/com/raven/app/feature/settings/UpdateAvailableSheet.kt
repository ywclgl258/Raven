@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenBottomSheetStyle
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import java.io.File

@Composable
internal fun UpdateInstallActions(
    state: UpdateUiState.Available,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onInstall: (File) -> Unit,
    readyFile: File?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsSecondaryButton(
            text = if (state.isDownloading) "取消下载" else "稍后再说",
            onClick = onDismiss,
            modifier = Modifier.weight(1f),
        )
        if (readyFile != null) {
            SettingsPrimaryButton(
                text = "立即安装",
                icon = RavenIcons.Outlined.SystemUpdate,
                onClick = { onInstall(readyFile) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_update_install_button"),
            )
        } else {
            SettingsPrimaryButton(
                text = if (state.isDownloading) "下载中…" else "下载更新",
                icon = RavenIcons.Outlined.CloudDownload,
                loading = state.isDownloading,
                onClick = onDownload,
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_update_download_button"),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdateAvailableSheet(
    state: UpdateUiState.Available,
    onDownload: () -> Unit,
    onInstall: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val release = state.release
    val readyFile = state.readyApk
    val progress = state.downloadProgress

    val downloading = state.isDownloading
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        title = "发现新版本 ${release.tagName}",
        subtitle = "${release.asset.fileName} · ${RavenFormatters.formatByteSize(release.asset.sizeBytes)}",
        trailingAction = { RavenSheetDoneAction(text = "完成", onClick = onDismiss) },
        modifier = Modifier.testTag("settings_update_sheet"),
        // 下载中误触背景会丢掉已下载的分块，必须走"取消下载"这个显式操作。
        style = RavenBottomSheetStyle(dismissOnScrimClick = !downloading),
    ) {
        RavenSheetContentColumn(spacing = 14.dp) {
            ReleaseNotes(release)

            UpdateDownloadStatus(state, progress)

            val err = state.downloadError
            if (!err.isNullOrBlank()) {
                SettingsNoticeBanner(
                    title = "更新失败",
                    message = err,
                    tone = RavenStatusTone.ERROR,
                )
            }

            if (readyFile != null) {
                SettingsNoticeBanner(
                    title = "完整性与签名已通过校验",
                    message = "安装包已完成字节长度、SHA-256 及应用签名证书链校验，可直接调用系统安装器。",
                    tone = RavenStatusTone.SUCCESS,
                )
            }

            UpdateInstallActions(state, onDismiss, onDownload, onInstall, readyFile)
        }
    }
}
