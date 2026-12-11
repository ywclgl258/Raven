package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.security.BackupFormat
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import androidx.compose.foundation.lazy.LazyListScope

internal fun LazyListScope.importPassword(
    uiState: BackupRestoreUiState,
    importActions: BackupImportActions,
    form: BackupFormState,
) {
    item(key = "import_password_section") {
        RavenGroupedSection(
            title = "第二步：输入密码并解密校验",
            footer = "解密后将先展示完整数据结构预览与合并说明，确认前不会修改本地数据库。",
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsTextField(
                    value = uiState.importPassword,
                    onValueChange = importActions.onImportPasswordChange,
                    modifier = Modifier.testTag("backup_import_password_field"),
                    options = SettingsTextFieldOptions(
                        label = "备份解密密码",
                        placeholder = "输入导出此备份时设置的密码",
                        isPassword = true,
                        passwordVisible = form.importPwdVisible,
                        onTogglePasswordVisibility = { form.importPwdVisible = !form.importPwdVisible },
                        enabled = !uiState.isDecrypting,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { if (uiState.canDecryptImport) importActions.onDecryptImport() },
                        ),
                    ),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsSecondaryButton(
                        text = "取消",
                        enabled = !uiState.isDecrypting,
                        onClick = importActions.onCancelImport,
                        modifier = Modifier.weight(1f),
                    )
                    SettingsPrimaryButton(
                        text = if (uiState.isDecrypting) "正在解密校验…" else "解密并预览",
                        icon = RavenIcons.Outlined.LockOpen,
                        loading = uiState.isDecrypting,
                        enabled = uiState.canDecryptImport,
                        onClick = importActions.onDecryptImport,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("backup_import_decrypt_button"),
                    )
                }
            }
        }
    }
}

internal fun LazyListScope.importFilePicker(
    uiState: BackupRestoreUiState,
    importActions: BackupImportActions,
    colors: RavenExtendedColors,
) {
    item(key = "import_pick_section") {
        RavenGroupedSection(
            title = "第一步：选择备份文件",
            footer = "支持 RVNBK02、RVNBK01 和旧版 R34V 的 R34VBK01 加密备份。",
        ) {
            RavenGroupedRow(
                title = if (uiState.hasSelectedImportFile) "重新选择备份文件" else "从设备存储选择备份文件",
                subtitle = if (uiState.hasSelectedImportFile) {
                    "已加载 ${RavenFormatters.formatByteSize(uiState.importFileSizeBytes.toLong())}"
                } else {
                    "通过系统文件选择器安全读取，恢复后自动释放 URI 授权"
                },
                icon = RavenIcons.Outlined.FileOpen,
                iconTint = colors.crimson,
                showChevron = true,
                enabled = !uiState.isDecrypting && !uiState.isRestoring,
                trailingContent = uiState.detectedImportFormat?.let { fmt ->
                    {
                        RavenStatusPill(
                            text = formatBadgeLabel(fmt),
                            tone = if (fmt == BackupFormat.LEGACY_R34V_V1) {
                                RavenStatusTone.WARNING
                            } else {
                                RavenStatusTone.ACCENT
                            },
                        )
                    }
                },
                onClick = importActions.onStartImportPicker,
                modifier = Modifier.testTag("backup_import_pick_button"),
            )
        }
    }
}

internal fun LazyListScope.importResult(uiState: BackupRestoreUiState) {
    val importErr = uiState.importError
    if (!importErr.isNullOrBlank()) {
        item(key = "import_error_banner") {
            SettingsNoticeBanner(
                title = "导入未完成",
                message = importErr,
                tone = RavenStatusTone.ERROR,
                announceChanges = true,
            )
        }
    }

    val restored = uiState.restoreCompleted
    if (restored != null) {
        item(key = "import_completed_banner") {
            val summary = restored.mergedSummary
            SettingsNoticeBanner(
                title = "合并恢复完成（${formatBadgeLabel(restored.format)}）",
                message = "合并后合计：收藏 ${summary.favoritesCount} 项 · " +
                    "历史 ${summary.totalHistoryCount} 项 · 片单 ${summary.shelvesCount} 个（${summary.shelfItemsCount} 项）· " +
                    "书签 ${summary.totalBookmarksCount} 个 · 订阅 ${summary.tagSubscriptionsCount} 项。已自动释放临时文件读取授权。",
                tone = RavenStatusTone.SUCCESS,
                modifier = Modifier.testTag("backup_import_success_banner"),
                announceChanges = true,
            )
        }
    }
}

internal fun LazyListScope.importBackup(
    uiState: BackupRestoreUiState,
    importActions: BackupImportActions,
    form: BackupFormState,
    colors: RavenExtendedColors,
) {
    importFilePicker(uiState, importActions, colors)

    if (uiState.hasSelectedImportFile && uiState.importPreview == null) {
        importPassword(uiState, importActions, form)
    }

    val preview = uiState.importPreview
    if (preview != null) {
        item(key = "import_preview_card") {
            ImportPreviewCard(uiState, importActions, colors, preview)
        }
    }

    importResult(uiState)
}
