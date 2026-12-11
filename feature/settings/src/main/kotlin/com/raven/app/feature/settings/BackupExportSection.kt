package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.security.BackupCodec
import androidx.compose.foundation.lazy.LazyListScope

@Composable
internal fun ExportPasswordFields(
    uiState: BackupRestoreUiState,
    exportActions: BackupExportActions,
    form: BackupFormState,
) {
    SettingsTextField(
        value = uiState.exportPassword,
        onValueChange = exportActions.onExportPasswordChange,
        modifier = Modifier.testTag("backup_export_password_field"),
        options = SettingsTextFieldOptions(
            label = "备份密码（至少 ${BackupCodec.MIN_PASSWORD_LENGTH} 位）",
            placeholder = "输入强密码",
            isPassword = true,
            passwordVisible = form.exportPwdVisible,
            onTogglePasswordVisibility = { form.exportPwdVisible = !form.exportPwdVisible },
            enabled = !uiState.isExporting,
            isError = uiState.exportPassword.isNotEmpty() &&
                uiState.exportPassword.length < BackupCodec.MIN_PASSWORD_LENGTH,
            supportingText = if (uiState.exportPassword.isNotEmpty() &&
                uiState.exportPassword.length < BackupCodec.MIN_PASSWORD_LENGTH
            ) {
                "密码长度至少需要 ${BackupCodec.MIN_PASSWORD_LENGTH} 个字符"
            } else {
                "输出格式：Raven 原生加密包 (RVNBK02)"
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next,
            ),
        ),
    )

    SettingsTextField(
        value = uiState.exportPasswordConfirm,
        onValueChange = exportActions.onExportPasswordConfirmChange,
        modifier = Modifier.testTag("backup_export_confirm_field"),
        options = SettingsTextFieldOptions(
            label = "确认备份密码",
            placeholder = "再次输入相同密码",
            isPassword = true,
            passwordVisible = form.exportPwdVisible,
            onTogglePasswordVisibility = { form.exportPwdVisible = !form.exportPwdVisible },
            enabled = !uiState.isExporting,
            isError = uiState.exportPasswordConfirm.isNotEmpty() &&
                uiState.exportPassword != uiState.exportPasswordConfirm,
            supportingText = uiState.exportPasswordValidationError,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = { if (uiState.canStartExport) exportActions.onStartExportPicker() },
            ),
        ),
    )
}

@Composable
internal fun ExportForm(
    uiState: BackupRestoreUiState,
    exportActions: BackupExportActions,
    form: BackupFormState,
) {
    RavenGroupedSection(
        title = "设置备份加密密码",
        footer = "请妥善保管备份密码；密码不会存储在设备中，遗忘后将无法解密备份文件。",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ExportPasswordFields(uiState, exportActions, form)

            SettingsPrimaryButton(
                text = if (uiState.isExporting) "正在加密并导出…" else "选择保存位置并导出",
                icon = RavenIcons.Outlined.EnhancedEncryption,
                loading = uiState.isExporting,
                success = uiState.exportCompleted != null,
                failure = !uiState.exportError.isNullOrBlank(),
                enabled = uiState.canStartExport,
                onClick = exportActions.onStartExportPicker,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("backup_export_submit_button"),
            )
        }
    }
}

internal fun LazyListScope.exportBackup(
    uiState: BackupRestoreUiState,
    exportActions: BackupExportActions,
    form: BackupFormState,
) {
    item(key = "export_form_section") {
        ExportForm(uiState, exportActions, form)
    }

    val exportErr = uiState.exportError
    if (!exportErr.isNullOrBlank()) {
        item(key = "export_error_banner") {
            SettingsNoticeBanner(
                title = "导出失败",
                message = exportErr,
                tone = RavenStatusTone.ERROR,
                announceChanges = true,
            )
        }
    }

    val exported = uiState.exportCompleted
    if (exported != null) {
        item(key = "export_completed_card") {
            SettingsNoticeBanner(
                title = "加密备份已导出（RVNBK02）",
                message = "体积：${RavenFormatters.formatByteSize(exported.encryptedBytes.toLong())}\n${exported.summary.toDisplayText()}",
                tone = RavenStatusTone.SUCCESS,
                modifier = Modifier.testTag("backup_export_success_banner"),
                announceChanges = true,
            )
        }
    }
}
