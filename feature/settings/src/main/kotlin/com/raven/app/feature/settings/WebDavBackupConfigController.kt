package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.security.WebDavConfig
import com.raven.app.core.security.WebDavCredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class WebDavBackupConfigController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupRestoreUiState>,
    private val dispatchers: AppDispatchers,
    private val store: WebDavCredentialStore?,
    private val client: WebDavSyncClient?,
    private val preferences: PreferencesRepository?,
    private val discardPreview: () -> Unit,
) {
    private var savedConfig: WebDavConfig? = null

    fun load() {
        if (store == null && preferences == null) return
        scope.launch {
            val config = withContext(dispatchers.io) {
                runCatching { store?.load() }.getOrNull()
            }
            savedConfig = config
            state.update { current ->
                current.copy(
                    webDavEndpointUrl = config?.endpointUrl ?: current.webDavEndpointUrl,
                    webDavUsername = config?.username ?: current.webDavUsername,
                    webDavPassword = config?.password ?: current.webDavPassword,
                    webDavPassphrase = config?.backupPassphrase ?: current.webDavPassphrase,
                    webDavRemoteFileName = config?.remoteFileName ?: current.webDavRemoteFileName,
                    webDavSaved = config != null,
                    webDavHasUnsavedChanges = false,
                    webDavAutoSyncEnabled = config?.autoSyncEnabled ?: current.webDavAutoSyncEnabled,
                )
            }
        }
    }

    fun updateAutoSyncEnabled(enabled: Boolean) {
        val store = store
        val saved = savedConfig
        val nextDraft = currentDraft().copy(autoSyncEnabled = enabled)
        if (store != null && saved != null && !state.value.isWebDavBusy &&
            nextDraft.copy(autoSyncEnabled = saved.autoSyncEnabled) == saved
        ) {
            state.update { it.copy(webDavAutoSyncEnabled = enabled, webDavError = null) }
            scope.launch {
                val persisted = runCatching { withConfigLock { store.save(nextDraft) } }.getOrNull()
                if (persisted != null) {
                    savedConfig = persisted
                    state.update {
                        it.copy(
                            webDavAutoSyncEnabled = persisted.autoSyncEnabled,
                            webDavSaved = true,
                            webDavHasUnsavedChanges = false,
                            webDavStatusMessage = if (persisted.autoSyncEnabled) {
                                "已开启自动上传加密备份"
                            } else {
                                "已关闭自动上传加密备份"
                            },
                        )
                    }
                } else {
                    state.update {
                        it.copy(
                            webDavAutoSyncEnabled = enabled,
                            webDavHasUnsavedChanges = true,
                            webDavStatusMessage = null,
                        )
                    }
                }
            }
            return
        }
        state.update {
            it.copy(
                webDavAutoSyncEnabled = enabled,
                webDavHasUnsavedChanges = saved == null || nextDraft != saved,
                webDavStatusMessage = null,
            )
        }
    }

    fun updateDraft(update: (BackupRestoreUiState) -> BackupRestoreUiState) {
        discardPreview()
        state.update { current ->
            val updated = update(current)
            val draft = updated.toWebDavConfig()
            val hasUnsaved = if (savedConfig == null) {
                draft.endpointUrl.isNotBlank() || draft.username.isNotBlank() ||
                    draft.password.isNotBlank() || draft.backupPassphrase.isNotBlank()
            } else {
                draft != savedConfig
            }
            updated.copy(
                webDavHasUnsavedChanges = hasUnsaved,
                webDavError = null,
                webDavPullPreview = null,
                webDavStatusMessage = null,
            )
        }
    }

    fun currentDraft(): WebDavConfig = state.value.toWebDavConfig()

    // The upload holds the sync lock through credential persistence.
    fun saveAfterPush(draft: WebDavConfig): Result<WebDavConfig>? =
        store?.let { runCatching { it.save(draft) } }

    fun recordSavedAfterPush(saved: WebDavConfig) {
        savedConfig = saved
    }

    fun save() {
        val store = store ?: return
        if (state.value.isWebDavBusy) return
        scope.launch {
            state.update {
                it.copy(isWebDavBusy = true, webDavError = null, webDavStatusMessage = null, webDavWarnings = emptyList())
            }
            try {
                val saved = withConfigLock {
                    val draft = WebDavCredentialStore.validateAndNormalize(currentDraft())
                    val existing = store.load()
                    if (existing != null && existing.copy(password = draft.password, autoSyncEnabled = draft.autoSyncEnabled) != draft) {
                        preferences?.clearWebDavSyncState()
                    }
                    store.save(draft).also { normalized ->
                        check(store.load() == normalized) { "配置写入后未能从本机加密存储读回，请重新保存" }
                    }
                }
                savedConfig = saved
                state.update {
                    it.copy(
                        webDavEndpointUrl = saved.endpointUrl,
                        webDavUsername = saved.username,
                        webDavPassword = saved.password,
                        webDavPassphrase = saved.backupPassphrase,
                        webDavRemoteFileName = saved.remoteFileName,
                        webDavAutoSyncEnabled = saved.autoSyncEnabled,
                        webDavSaved = true,
                        webDavHasUnsavedChanges = false,
                        isWebDavBusy = false,
                        webDavStatusMessage = "WebDAV 配置已使用 AES-256-GCM 加密保存在本地",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                state.update {
                    it.copy(
                        isWebDavBusy = false,
                        webDavSaved = false,
                        webDavError = e.message ?: "WebDAV 配置校验失败",
                    )
                }
            }
        }
    }

    fun clear() {
        val store = store ?: return
        if (state.value.isWebDavBusy) return
        scope.launch {
            state.update { it.copy(isWebDavBusy = true, webDavError = null, webDavStatusMessage = null) }
            try {
                withConfigLock {
                    preferences?.clearWebDavSyncState()
                    store.clear()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                state.update {
                    it.copy(
                        isWebDavBusy = false,
                        webDavError = e.message ?: "清除本机 WebDAV 凭据失败，配置仍可能保留在本机",
                    )
                }
                return@launch
            }
            discardPreview()
            savedConfig = null
            state.update {
                it.copy(
                    webDavEndpointUrl = "",
                    webDavUsername = "",
                    webDavPassword = "",
                    webDavPassphrase = "",
                    webDavRemoteFileName = WebDavConfig.DEFAULT_REMOTE_FILE_NAME,
                    webDavAutoSyncEnabled = false,
                    webDavSaved = false,
                    webDavHasUnsavedChanges = false,
                    webDavPullPreview = null,
                    isWebDavBusy = false,
                    webDavError = null,
                    webDavStatusMessage = "已清除本地保存的 WebDAV 凭据",
                )
            }
        }
    }

    private suspend fun <T> withConfigLock(operation: suspend () -> T): T =
        if (client == null) withContext(dispatchers.io) { operation() } else client.withSyncLock(operation)
}

internal fun BackupRestoreUiState.toWebDavConfig(): WebDavConfig = WebDavConfig(
    endpointUrl = webDavEndpointUrl,
    username = webDavUsername,
    password = webDavPassword,
    backupPassphrase = webDavPassphrase,
    remoteFileName = webDavRemoteFileName,
    autoSyncEnabled = webDavAutoSyncEnabled,
)
