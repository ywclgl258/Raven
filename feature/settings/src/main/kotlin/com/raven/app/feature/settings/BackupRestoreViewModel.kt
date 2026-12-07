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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Coordinates encrypted document backups and WebDAV sync for [BackupRestoreScreen]. */
class BackupRestoreViewModel(
    private val backupDataRepository: BackupDataRepository,
    private val backupCodec: BackupCodec,
    private val backupValidator: BackupValidator,
    private val safBridge: BackupSafBridge,
    private val appInfo: RavenAppInfo,
    private val dispatchers: AppDispatchers,
    private val webDavCredentialStore: WebDavCredentialStore? = null,
    private val webDavSyncClient: WebDavSyncClient? = null,
    private val preferencesRepository: PreferencesRepository? = null,
    private val appLockCoordinator: AppLockSessionCoordinator? = null,
) : ViewModel() {
    private val ownerRevision: Long?
        get() {
            val state = appLockCoordinator?.state?.value ?: return 0L
            return state.sessionRevision.takeIf { state.allowsOwnerAccess }
        }
    internal val allowsOwnerAccess: Boolean get() = ownerRevision != null

    private val _uiState = MutableStateFlow(BackupRestoreUiState(ownerSessionRevision = ownerRevision))
    val uiState: StateFlow<BackupRestoreUiState> = _uiState.asStateFlow()
    private var session: OwnerSession? = null

    init {
        currentOwnerSession()
        val coordinator = appLockCoordinator
        if (coordinator != null) {
            viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                coordinator.state.map { state -> state.sessionRevision.takeIf { state.allowsOwnerAccess } }
                    .distinctUntilChanged()
                    .collect { currentOwnerSession() }
            }
        }
    }

    fun selectTab(tab: BackupRestoreTab) = withOwner { _uiState.update { it.copy(activeTab = tab) } }

    fun updateExportPassword(value: String) = withOwner {
        _uiState.update { if (it.exportPassword == value) it else it.copy(exportPassword = value, exportError = null, exportCompleted = null) }
    }

    fun updateExportPasswordConfirm(value: String) = withOwner {
        _uiState.update { if (it.exportPasswordConfirm == value) it else it.copy(exportPasswordConfirm = value, exportError = null, exportCompleted = null) }
    }

    fun onExportPasswordRequired() = withOwner {
        _uiState.update { it.copy(exportError = "已保留所选文件。请重新输入密码并点击导出。") }
    }

    fun onDocumentPickerUnavailable(tab: BackupRestoreTab) = withOwner {
        val message = "系统文件选择器不可用"
        _uiState.update { if (tab == BackupRestoreTab.IMPORT) it.copy(importError = message) else it.copy(exportError = message) }
    }

    fun exportToUri(uri: Uri?) = exportToDocument(uri?.toString())
    fun exportToDocument(documentUri: String?) = useDocument(documentUri) { exporter.exportToDocument(it) }

    fun selectImportUri(uri: Uri?) = selectImportDocument(uri?.toString())
    fun selectImportDocument(documentUri: String?) = useDocument(documentUri) { importer.selectImportDocument(it) }

    fun updateImportPassword(value: String) = withOwner {
        _uiState.update { it.copy(importPassword = value, importError = null) }
    }

    fun decryptAndPreviewImport() = withOwner { importer.decryptAndPreviewImport() }
    fun confirmAndRestoreImport() = withOwner { importer.confirmAndRestoreImport() }
    fun cancelStagedImport() = withOwner { importer.cancelStagedImport() }

    fun updateWebDavEndpointUrl(value: String) = withOwner { config.updateDraft { it.copy(webDavEndpointUrl = value) } }
    fun updateWebDavUsername(value: String) = withOwner { config.updateDraft { it.copy(webDavUsername = value) } }
    fun updateWebDavPassword(value: String) = withOwner { config.updateDraft { it.copy(webDavPassword = value) } }
    fun updateWebDavPassphrase(value: String) = withOwner { config.updateDraft { it.copy(webDavPassphrase = value) } }
    fun updateWebDavRemoteFileName(value: String) = withOwner { config.updateDraft { it.copy(webDavRemoteFileName = value) } }
    fun updateWebDavAutoSyncEnabled(enabled: Boolean) = withOwner { config.updateAutoSyncEnabled(enabled) }
    fun saveWebDavConfig() = withOwner { config.save() }
    fun clearWebDavConfig() = withOwner { config.clear() }

    fun testWebDavConnection() = withOwner { upload.testConnection() }
    fun pushWebDavBackup() = withOwner { upload.push(forceOverwrite = false) }
    fun forceOverwriteWebDavBackup() = withOwner { upload.push(forceOverwrite = true) }

    fun smartMergeWebDavConflict() = withOwner { restore.smartMergeConflict() }
    fun pullAndPreviewWebDavBackup() = withOwner { restore.pullAndPreview() }
    fun confirmWebDavRestore() = withOwner { restore.confirmRestore() }
    fun cancelWebDavPullPreview() = withOwner { restore.cancelPreview() }

    private inline fun withOwner(action: OwnerSession.() -> Unit) {
        currentOwnerSession()?.action()
    }

    private inline fun useDocument(uri: String?, action: OwnerSession.(String) -> Unit) {
        if (uri.isNullOrBlank()) return
        val owner = currentOwnerSession()
        if (owner == null) safBridge.releaseUriGrant(uri) else owner.action(uri)
    }

    private fun currentOwnerSession(): OwnerSession? {
        if (!viewModelScope.isActive) return null
        val revision = ownerRevision
        val previous = session
        if (previous?.revision == revision) return previous

        previous?.close()
        val next = revision?.let(::OwnerSession)
        session = next
        _uiState.value = BackupRestoreUiState(
            activeTab = _uiState.value.activeTab,
            ownerSessionRevision = revision,
        )
        next?.load()
        return next
    }

    override fun onCleared() {
        session?.close()
        session = null
        _uiState.value = BackupRestoreUiState(ownerSessionRevision = null)
    }

    private inner class OwnerSession(val revision: Long) {
        private val scope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))
        val exporter = BackupExportController(
            scope, _uiState, backupDataRepository, backupCodec, backupValidator, safBridge, appInfo, dispatchers,
        )
        val importer = BackupImportController(
            scope, _uiState, backupDataRepository, backupCodec, backupValidator, safBridge, appInfo, dispatchers,
        )
        private val summary = WebDavBackupSummary(scope, _uiState, dispatchers, backupDataRepository, backupValidator, appInfo)
        val restore = WebDavBackupRestoreController(scope, _uiState, webDavSyncClient, summary)
        val config = WebDavBackupConfigController(
            scope, _uiState, dispatchers, webDavCredentialStore, webDavSyncClient, preferencesRepository,
            restore::discardPreview,
        )
        val upload = WebDavBackupUploadController(scope, _uiState, webDavSyncClient, config, summary)

        fun load() {
            config.load()
            val repository = preferencesRepository ?: return
            scope.launch {
                val revisions = repository.settings.map { it.webDavLastSyncAt to it.webDavAutoSync }.distinctUntilChanged()
                val drafts = _uiState.map { it.toWebDavConfig() }.distinctUntilChanged()
                combine(revisions, drafts) { (lastSync, sync), draft ->
                    val targetMatches = webDavSyncClient?.matchesTarget(draft, sync.targetKey) == true
                    Triple(lastSync, targetMatches && sync.hasConflict, if (targetMatches) sync.retryAfter else 0L)
                }.distinctUntilChanged()
                    .collect { (lastSync, conflict, retryAfter) ->
                        _uiState.update {
                            it.copy(
                                webDavLastSyncAt = lastSync,
                                webDavAutoSyncConflict = conflict,
                                webDavAutoSyncRetryAfter = retryAfter,
                            )
                        }
                        if (conflict) summary.refreshLocal()
                    }
            }
        }

        fun close() {
            scope.cancel()
            importer.releaseStagedImport()
            restore.discardPreview()
        }
    }

    companion object {
        const val MAX_BACKUP_WIRE_BYTES: Int =
            RavenBackupPayload.MAX_PLAINTEXT_BYTES + BackupCodec.HEADER_BYTES + BackupCodec.GCM_TAG_BYTES
    }
}
