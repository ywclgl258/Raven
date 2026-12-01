package com.raven.app.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.WebDavCredentialStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Coordinates encrypted document backups and WebDAV sync for [BackupRestoreScreen]. */
class BackupRestoreViewModel(
    backupDataRepository: BackupDataRepository,
    backupCodec: BackupCodec,
    backupValidator: BackupValidator,
    safBridge: BackupSafBridge,
    appInfo: RavenAppInfo,
    dispatchers: AppDispatchers,
    webDavCredentialStore: WebDavCredentialStore? = null,
    webDavSyncClient: WebDavSyncClient? = null,
    preferencesRepository: PreferencesRepository? = null,
) : ViewModel() {
    private val _uiState = MutableStateFlow(BackupRestoreUiState())
    val uiState: StateFlow<BackupRestoreUiState> = _uiState.asStateFlow()

    private val exporter = BackupExportController(
        viewModelScope, _uiState, backupDataRepository, backupCodec, backupValidator, safBridge, appInfo, dispatchers,
    )
    private val importer = BackupImportController(
        viewModelScope, _uiState, backupDataRepository, backupCodec, backupValidator, safBridge, appInfo, dispatchers,
    )
    private val webDavSummary = WebDavBackupSummary(
        viewModelScope, _uiState, dispatchers, backupDataRepository, backupValidator, appInfo,
    )
    private val webDavRestore = WebDavBackupRestoreController(
        viewModelScope, _uiState, webDavSyncClient, webDavSummary,
    )
    private val webDavConfig = WebDavBackupConfigController(
        viewModelScope, _uiState, dispatchers, webDavCredentialStore, webDavSyncClient, preferencesRepository,
        webDavRestore::discardPreview,
    )
    private val webDavUpload = WebDavBackupUploadController(
        viewModelScope, _uiState, webDavSyncClient, webDavConfig, webDavSummary,
    )

    init {
        webDavConfig.load()
        preferencesRepository?.let { repository ->
            viewModelScope.launch {
                repository.settings.map { it.webDavLastSyncAt to it.webDavAutoSync }
                    .distinctUntilChanged()
                    .collect { (lastSync, sync) ->
                        _uiState.update {
                            it.copy(
                                webDavLastSyncAt = lastSync,
                                webDavAutoSyncConflict = sync.hasConflict,
                                webDavAutoSyncRetryAfter = sync.retryAfter,
                            )
                        }
                        if (sync.hasConflict) {
                            webDavSummary.refreshLocal()
                        }
                    }
            }
        }
    }

    fun selectTab(tab: BackupRestoreTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun updateExportPassword(value: String) {
        // Clear the previous result as soon as the next export is edited.
        _uiState.update { it.copy(exportPassword = value, exportError = null, exportCompleted = null) }
    }

    fun updateExportPasswordConfirm(value: String) {
        _uiState.update { it.copy(exportPasswordConfirm = value, exportError = null, exportCompleted = null) }
    }

    fun onExportPasswordRequired() {
        _uiState.update { it.copy(exportError = "已保留所选文件。请重新输入密码并点击导出。") }
    }

    fun onDocumentPickerUnavailable(tab: BackupRestoreTab) {
        val message = "系统文件选择器不可用"
        _uiState.update { if (tab == BackupRestoreTab.IMPORT) it.copy(importError = message) else it.copy(exportError = message) }
    }

    fun exportToUri(uri: Uri?) = exportToDocument(uri?.toString())
    fun exportToDocument(documentUri: String?) = exporter.exportToDocument(documentUri)

    fun selectImportUri(uri: Uri?) = selectImportDocument(uri?.toString())
    fun selectImportDocument(documentUri: String?) = importer.selectImportDocument(documentUri)

    fun updateImportPassword(value: String) {
        _uiState.update { it.copy(importPassword = value, importError = null) }
    }

    fun decryptAndPreviewImport() = importer.decryptAndPreviewImport()
    fun confirmAndRestoreImport() = importer.confirmAndRestoreImport()
    fun cancelStagedImport() = importer.cancelStagedImport()

    fun updateWebDavEndpointUrl(value: String) = webDavConfig.updateDraft { it.copy(webDavEndpointUrl = value) }
    fun updateWebDavUsername(value: String) = webDavConfig.updateDraft { it.copy(webDavUsername = value) }
    fun updateWebDavPassword(value: String) = webDavConfig.updateDraft { it.copy(webDavPassword = value) }
    fun updateWebDavPassphrase(value: String) = webDavConfig.updateDraft { it.copy(webDavPassphrase = value) }
    fun updateWebDavRemoteFileName(value: String) = webDavConfig.updateDraft { it.copy(webDavRemoteFileName = value) }
    fun updateWebDavAutoSyncEnabled(enabled: Boolean) = webDavConfig.updateAutoSyncEnabled(enabled)
    fun saveWebDavConfig() = webDavConfig.save()
    fun clearWebDavConfig() = webDavConfig.clear()

    fun testWebDavConnection() = webDavUpload.testConnection()
    fun pushWebDavBackup() = webDavUpload.push(forceOverwrite = false)
    fun forceOverwriteWebDavBackup() = webDavUpload.push(forceOverwrite = true)

    fun smartMergeWebDavConflict() = webDavRestore.smartMergeConflict()
    fun pullAndPreviewWebDavBackup() = webDavRestore.pullAndPreview()
    fun confirmWebDavRestore() = webDavRestore.confirmRestore()
    fun cancelWebDavPullPreview() = webDavRestore.cancelPreview()

    override fun onCleared() {
        importer.releaseStagedImport()
        webDavRestore.discardPreview()
        super.onCleared()
    }

    companion object {
        const val MAX_BACKUP_WIRE_BYTES: Int =
            RavenBackupPayload.MAX_PLAINTEXT_BYTES + BackupCodec.HEADER_BYTES + BackupCodec.GCM_TAG_BYTES
    }
}
