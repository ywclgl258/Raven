@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import androidx.compose.foundation.lazy.LazyListScope

@Composable
internal fun WebDavTransferButtons(
    uiState: BackupRestoreUiState,
    webDavActions: WebDavBackupActions,
    form: BackupFormState,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        SettingsSecondaryButton(
            text = if (uiState.webDavHasUnsavedChanges) "保存配置*" else "保存配置",
            icon = RavenIcons.Outlined.Save,
            enabled = !uiState.isWebDavBusy,
            onClick = webDavActions.onSaveWebDavConfig,
            modifier = Modifier.testTag("webdav_save_button"),
        )
        SettingsSecondaryButton(
            text = "测试连接",
            icon = RavenIcons.Outlined.NetworkCheck,
            enabled = !uiState.isWebDavBusy,
            onClick = webDavActions.onTestWebDavConnection,
            modifier = Modifier.testTag("webdav_test_button"),
        )
        if (uiState.webDavSaved) {
            SettingsSecondaryButton(
                text = "清除配置",
                icon = RavenIcons.Outlined.DeleteOutline,
                destructive = true,
                enabled = !uiState.isWebDavBusy,
                onClick = { form.showClearWebDavConfirm = true },
                modifier = Modifier.testTag("webdav_clear_button"),
            )
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsPrimaryButton(
            text = if (uiState.isWebDavBusy) "处理中…" else "上传加密备份",
            icon = RavenIcons.Outlined.CloudUpload,
            loading = uiState.isWebDavBusy,
            enabled = !uiState.isWebDavBusy,
            onClick = {
                if (uiState.webDavAutoSyncConflict) {
                    form.showOverwriteRemoteConfirm = true
                } else {
                    webDavActions.onPushWebDavBackup()
                }
            },
            modifier = Modifier
                .weight(1f)
                .testTag("webdav_push_button"),
        )
        SettingsSecondaryButton(
            text = "拉取并预览",
            icon = RavenIcons.Outlined.Restore,
            enabled = !uiState.isWebDavBusy && uiState.webDavPullPreview == null,
            onClick = webDavActions.onPullWebDavBackup,
            modifier = Modifier
                .weight(1f)
                .testTag("webdav_pull_button"),
        )
    }
}

internal fun LazyListScope.webDavResults(uiState: BackupRestoreUiState) {
    val screenTones = webDavScreenTones(uiState)
    val davRestored = uiState.webDavRestoreCompleted
    if (davRestored != null) {
        item(key = "webdav_restore_completed_banner") {
            val summary = davRestored.mergedSummary
            SettingsNoticeBanner(
                title = "云端备份合并恢复完成（${formatBadgeLabel(davRestored.format)}）",
                message = "合并后合计：收藏 ${summary.favoritesCount} 项 · 历史 ${summary.totalHistoryCount} 项 · 片单 ${summary.shelvesCount} 个（${summary.shelfItemsCount} 项）· 书签 ${summary.totalBookmarksCount} 个 · 订阅 ${summary.tagSubscriptionsCount} 项。",
                icon = statusIconFor(RavenStatusTone.SUCCESS),
                tone = resolveStatusTone(RavenStatusTone.SUCCESS, screenTones),
                modifier = Modifier.testTag("webdav_restore_success_banner"),
            )
        }
    }

    uiState.webDavWarnings.forEachIndexed { index, warning ->
        item(key = "webdav_warning_$index") {
            SettingsNoticeBanner(
                message = warning,
                icon = statusIconFor(RavenStatusTone.WARNING),
                tone = resolveStatusTone(RavenStatusTone.WARNING, screenTones),
                modifier = Modifier.testTag("webdav_warning_banner"),
            )
        }
    }

    val davStatus = uiState.webDavStatusMessage
    if (!davStatus.isNullOrBlank()) {
        item(key = "webdav_status_banner") {
            SettingsNoticeBanner(
                title = "WebDAV 同步状态",
                message = davStatus,
                icon = statusIconFor(RavenStatusTone.SUCCESS),
                tone = resolveStatusTone(RavenStatusTone.SUCCESS, screenTones),
                modifier = Modifier.testTag("webdav_status_banner"),
            )
        }
    }

    val davErr = uiState.webDavError
    if (!davErr.isNullOrBlank()) {
        item(key = "webdav_error_banner") {
            SettingsNoticeBanner(
                title = "WebDAV 操作未完成",
                message = davErr,
                icon = statusIconFor(RavenStatusTone.ERROR),
                tone = resolveStatusTone(RavenStatusTone.ERROR, screenTones),
                modifier = Modifier.testTag("webdav_error_banner"),
            )
        }
    }
}

internal fun LazyListScope.webDavBackup(
    uiState: BackupRestoreUiState,
    webDavActions: WebDavBackupActions,
    form: BackupFormState,
    colors: RavenExtendedColors,
) {
    val screenTones = webDavScreenTones(uiState)
    item(key = "webdav_form_section") {
        WebDavForm(uiState, webDavActions, form)
    }

    if (uiState.webDavAutoSyncConflict) {
        item(key = "webdav_auto_sync_conflict") {
            WebDavConflictDiffCard(
                localSummary = uiState.webDavPullPreview?.localSummary ?: uiState.webDavLocalSummary,
                remoteSummary = uiState.webDavPullPreview?.summary,
                isBusy = uiState.isWebDavBusy,
                onSmartMerge = webDavActions.onSmartMergeWebDavConflict,
                onPullPreview = webDavActions.onPullWebDavBackup,
                onRequestOverwrite = { form.showOverwriteRemoteConfirm = true },
                screenTones = screenTones,
                modifier = Modifier.testTag("webdav_auto_sync_conflict"),
            )
        }
    } else if (uiState.webDavAutoSyncEnabled && uiState.webDavAutoSyncRetryAfter > 0L) {
        item(key = "webdav_auto_sync_backoff") {
            SettingsNoticeBanner(
                title = "自动同步暂未完成",
                message = "下次自动重试时间不早于 ${SettingsFormatters.formatTimestamp(uiState.webDavAutoSyncRetryAfter)}。",
                icon = statusIconFor(RavenStatusTone.WARNING),
                tone = resolveStatusTone(RavenStatusTone.WARNING, screenTones),
            )
        }
    }

    val davPreview = uiState.webDavPullPreview
    if (davPreview != null) {
        item(key = "webdav_preview_card") {
            WebDavPreviewCard(uiState, webDavActions, colors, davPreview)
        }
    }

    webDavResults(uiState)
}
