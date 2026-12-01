package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.Stable

internal class BackupExportActions(
    val onExportPasswordChange: (String) -> Unit,
    val onExportPasswordConfirmChange: (String) -> Unit,
    val onStartExportPicker: () -> Unit,
)

internal class BackupImportActions(
    val onStartImportPicker: () -> Unit,
    val onImportPasswordChange: (String) -> Unit,
    val onDecryptImport: () -> Unit,
    val onConfirmRestore: () -> Unit,
    val onCancelImport: () -> Unit,
)

internal class WebDavBackupActions(
    val onWebDavEndpointChange: (String) -> Unit,
    val onWebDavUsernameChange: (String) -> Unit,
    val onWebDavPasswordChange: (String) -> Unit,
    val onWebDavPassphraseChange: (String) -> Unit,
    val onWebDavFileNameChange: (String) -> Unit,
    val onSaveWebDavConfig: () -> Unit,
    val onClearWebDavConfig: () -> Unit,
    val onTestWebDavConnection: () -> Unit,
    val onPushWebDavBackup: () -> Unit,
    val onPullWebDavBackup: () -> Unit,
    val onConfirmWebDavRestore: () -> Unit,
    val onCancelWebDavPreview: () -> Unit,
    val onToggleWebDavAutoSync: (Boolean) -> Unit,
    val onSmartMergeWebDavConflict: () -> Unit,
    val onForceOverwriteWebDavBackup: () -> Unit,
)

@Stable
internal class BackupFormState {
    var exportPwdVisible by mutableStateOf(false)
    var importPwdVisible by mutableStateOf(false)
    var webDavPwdVisible by mutableStateOf(false)
    var webDavPassphraseVisible by mutableStateOf(false)
    var showClearWebDavConfirm by mutableStateOf(false)
    var showOverwriteRemoteConfirm by mutableStateOf(false)

    companion object {
        val Saver = listSaver<BackupFormState, Boolean>(
            save = { form ->
                listOf(
                    form.exportPwdVisible, form.importPwdVisible, form.webDavPwdVisible,
                    form.webDavPassphraseVisible, form.showClearWebDavConfirm, form.showOverwriteRemoteConfirm,
                )
            },
            restore = { saved ->
                BackupFormState().apply {
                    exportPwdVisible = saved[0]
                    importPwdVisible = saved[1]
                    webDavPwdVisible = saved[2]
                    webDavPassphraseVisible = saved[3]
                    showClearWebDavConfirm = saved[4]
                    showOverwriteRemoteConfirm = saved[5]
                }
            },
        )
    }
}

@Composable
internal fun BackupConfirmations(webDavActions: WebDavBackupActions, form: BackupFormState) {
    if (form.showClearWebDavConfirm) {
        RavenConfirmDialog(
            onDismissRequest = { form.showClearWebDavConfirm = false },
            title = "清除本机 WebDAV 配置？",
            message = "将抹除本机加密保存的 WebDAV 服务器地址、账号密码与备份口令（远端已上传的备份文件不会被删除）。",
            confirmLabel = "确认清除",
            destructive = true,
            onConfirm = {
                form.showClearWebDavConfirm = false
                webDavActions.onClearWebDavConfig()
            },
            modifier = Modifier.testTag("webdav_clear_confirm_dialog"),
        )
    }

    if (form.showOverwriteRemoteConfirm) {
        RavenConfirmDialog(
            onDismissRequest = { form.showOverwriteRemoteConfirm = false },
            title = "强制覆盖远端 WebDAV 备份？",
            message = "检测到远端备份版本已发生变化。直接覆盖远端将丢失其他设备近期上传的收藏、进度或片单更新；建议优先使用「智能合并（推荐）」。确定要以本机快照覆盖远端吗？",
            confirmLabel = "确认覆盖远端",
            destructive = true,
            onConfirm = {
                form.showOverwriteRemoteConfirm = false
                webDavActions.onForceOverwriteWebDavBackup()
            },
            modifier = Modifier.testTag("webdav_overwrite_confirm_dialog"),
        )
    }
}
