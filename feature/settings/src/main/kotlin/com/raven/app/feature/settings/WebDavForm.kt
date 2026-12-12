package com.raven.app.feature.settings

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.security.BackupCodec

@Composable
internal fun WebDavCredentials(
    uiState: BackupRestoreUiState,
    webDavActions: WebDavBackupActions,
    form: BackupFormState,
) {
    SettingsTextField(
        value = uiState.webDavEndpointUrl,
        onValueChange = webDavActions.onWebDavEndpointChange,
        modifier = Modifier.testTag("webdav_endpoint_field"),
        options = SettingsTextFieldOptions(
            label = "WebDAV 服务器目录 URL",
            placeholder = "https://dav.example.com/raven",
            enabled = !uiState.isWebDavBusy,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next,
            ),
        ),
    )
    SettingsTextField(
        value = uiState.webDavUsername,
        onValueChange = webDavActions.onWebDavUsernameChange,
        modifier = Modifier.testTag("webdav_username_field"),
        options = SettingsTextFieldOptions(
            label = "账号 / 用户名",
            placeholder = "your-account",
            enabled = !uiState.isWebDavBusy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        ),
    )
    SettingsTextField(
        value = uiState.webDavPassword,
        onValueChange = webDavActions.onWebDavPasswordChange,
        modifier = Modifier.testTag("webdav_password_field"),
        options = SettingsTextFieldOptions(
            label = "WebDAV 密码 / 应用专用密码",
            isPassword = true,
            passwordVisible = form.webDavPwdVisible,
            onTogglePasswordVisibility = { form.webDavPwdVisible = !form.webDavPwdVisible },
            enabled = !uiState.isWebDavBusy,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next,
            ),
        ),
    )
    SettingsTextField(
        value = uiState.webDavPassphrase,
        onValueChange = webDavActions.onWebDavPassphraseChange,
        modifier = Modifier.testTag("webdav_passphrase_field"),
        options = SettingsTextFieldOptions(
            label = "备份文件加密口令（新备份至少 ${BackupCodec.MIN_PASSWORD_LENGTH} 个字符）",
            isPassword = true,
            passwordVisible = form.webDavPassphraseVisible,
            onTogglePasswordVisibility = { form.webDavPassphraseVisible = !form.webDavPassphraseVisible },
            enabled = !uiState.isWebDavBusy,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next,
            ),
        ),
    )
    SettingsTextField(
        value = uiState.webDavRemoteFileName,
        onValueChange = webDavActions.onWebDavFileNameChange,
        modifier = Modifier.testTag("webdav_filename_field"),
        options = SettingsTextFieldOptions(
            label = "远端文件名",
            placeholder = "raven-sync.rvnbk",
            enabled = !uiState.isWebDavBusy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        ),
    )

}

@Composable
internal fun WebDavAutoSync(uiState: BackupRestoreUiState, webDavActions: WebDavBackupActions) {
    RavenGroupedSwitchRow(
        title = "自动上传加密备份",
        subtitle = if (uiState.webDavSaved && !uiState.webDavHasUnsavedChanges) {
            "切换将自动保存；联网时定期备份本机变更，远端有未知版本时暂停上传。"
        } else {
            "保存配置后，联网时定期备份本机变更。远端出现未知版本时暂停上传。"
        },
        checked = uiState.webDavAutoSyncEnabled,
        onCheckedChange = webDavActions.onToggleWebDavAutoSync,
        enabled = !uiState.isWebDavBusy,
        modifier = Modifier.testTag("webdav_auto_sync_switch"),
    )

    if (uiState.webDavHasUnsavedChanges) {
        SettingsNoticeBanner(
            title = "有未保存更改",
            message = "当前 WebDAV 配置草稿尚未落盘，请点击「保存配置」以免离开页面后丢失。",
            icon = statusIconFor(RavenStatusTone.WARNING),
            tone = resolveStatusTone(RavenStatusTone.WARNING, webDavScreenTones(uiState)),
            modifier = Modifier.testTag("webdav_unsaved_banner"),
        )
    }
}

@Composable
internal fun WebDavForm(
    uiState: BackupRestoreUiState,
    webDavActions: WebDavBackupActions,
    form: BackupFormState,
) {
    RavenGroupedSection(
        title = "WebDAV 服务器与加密口令",
        footer = if (uiState.webDavLastSyncAt > 0L) {
            "仅支持 HTTPS WebDAV 地址；凭据与加密口令均经硬件级密钥加密保存于本机，最近同步时间：${SettingsFormatters.formatTimestamp(uiState.webDavLastSyncAt)}。"
        } else {
            "仅支持 HTTPS WebDAV 地址；上传前在本地先执行 RVNBK02 端到端加密，服务端无法窥探任何数据。"
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WebDavCredentials(uiState, webDavActions, form)
            WebDavAutoSync(uiState, webDavActions)

            WebDavTransferButtons(uiState, webDavActions, form)
        }
    }
}
