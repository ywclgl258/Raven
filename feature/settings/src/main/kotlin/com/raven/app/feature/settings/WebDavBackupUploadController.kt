package com.raven.app.feature.settings

import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.security.WebDavConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class WebDavBackupUploadController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupRestoreUiState>,
    private val client: WebDavSyncClient?,
    private val config: WebDavBackupConfigController,
    private val summary: WebDavBackupSummary,
) {
    fun testConnection() {
        val client = client ?: return
        if (state.value.isWebDavBusy) return
        scope.launch {
            state.update {
                it.copy(isWebDavBusy = true, webDavError = null, webDavStatusMessage = null, webDavWarnings = emptyList())
            }
            when (val outcome = client.testConnection(config.currentDraft())) {
                is WebDavSyncOutcome.Connected -> {
                    state.update { it.copy(isWebDavBusy = false, webDavStatusMessage = outcome.message) }
                }
                is WebDavSyncOutcome.Error -> {
                    state.update { it.copy(isWebDavBusy = false, webDavError = outcome.message) }
                }
                else -> state.update { it.copy(isWebDavBusy = false) }
            }
        }
    }

    fun push(forceOverwrite: Boolean) {
        val client = client ?: return
        if (state.value.isWebDavBusy) return
        scope.launch {
            state.update {
                it.copy(
                    isWebDavBusy = true,
                    webDavError = null,
                    webDavStatusMessage = null,
                    webDavWarnings = emptyList(),
                    webDavRestoreCompleted = null,
                )
            }
            val draft = config.currentDraft()
            var savedConfig: Result<WebDavConfig>? = null
            val outcome = client.withSyncLock {
                client.pushBackupLocked(draft, forceOverwrite = forceOverwrite).also { result ->
                    if (result is WebDavSyncOutcome.PushCompleted) {
                        savedConfig = config.saveAfterPush(draft)
                    }
                }
            }
            when (outcome) {
                is WebDavSyncOutcome.PushCompleted -> finishPush(outcome, savedConfig, forceOverwrite)
                is WebDavSyncOutcome.Error -> {
                    summary.refreshLocal()
                    state.update { it.copy(isWebDavBusy = false, webDavError = outcome.message) }
                }
                else -> state.update { it.copy(isWebDavBusy = false) }
            }
        }
    }

    private fun finishPush(outcome: WebDavSyncOutcome.PushCompleted, savedConfig: Result<WebDavConfig>?, forceOverwrite: Boolean) {
        val saved = savedConfig?.getOrNull()
        if (saved != null) {
            config.recordSavedAfterPush(saved)
        }
        val saveWarning = savedConfig?.exceptionOrNull()?.let {
            "上传已成功，但本机未能保存 WebDAV 配置（${it.message ?: "未知错误"}）。"
        }
        val sizeLabel = RavenFormatters.formatByteSize(outcome.uploadedBytes.toLong())
        val prefix = if (forceOverwrite) "已覆盖远端加密备份" else "已加密上传"
        val uploadMessage = "$prefix ($sizeLabel · ${outcome.summary.favoritesCount} 收藏 · ${outcome.summary.shelvesCount} 片单)"
        state.update {
            it.copy(
                webDavLastSyncAt = outcome.syncedAtMs,
                webDavAutoSyncConflict = false,
                webDavHasUnsavedChanges = if (saved != null) false else it.webDavHasUnsavedChanges,
                isWebDavBusy = false,
                webDavStatusMessage = uploadMessage,
                webDavWarnings = listOfNotNull(outcome.timestampWarning, saveWarning),
                webDavSaved = if (savedConfig == null) it.webDavSaved else saved != null,
                webDavEndpointUrl = saved?.endpointUrl ?: it.webDavEndpointUrl,
                webDavRemoteFileName = saved?.remoteFileName ?: it.webDavRemoteFileName,
            )
        }
    }
}
