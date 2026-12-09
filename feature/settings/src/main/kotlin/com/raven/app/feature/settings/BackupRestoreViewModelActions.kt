package com.raven.app.feature.settings

import android.net.Uri
import kotlinx.coroutines.flow.update

/**
 * BackupRestoreViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun BackupRestoreViewModel.selectTab(tab: BackupRestoreTab) = withOwner { _uiState.update { it.copy(activeTab = tab) } }

internal fun BackupRestoreViewModel.updateExportPassword(value: String) = withOwner {
        _uiState.update { if (it.exportPassword == value) it else it.copy(exportPassword = value, exportError = null, exportCompleted = null) }
    }

internal fun BackupRestoreViewModel.updateExportPasswordConfirm(value: String) = withOwner {
        _uiState.update { if (it.exportPasswordConfirm == value) it else it.copy(exportPasswordConfirm = value, exportError = null, exportCompleted = null) }
    }

internal fun BackupRestoreViewModel.onExportPasswordRequired() = withOwner {
        _uiState.update { it.copy(exportError = "已保留所选文件。请重新输入密码并点击导出。") }
    }

internal fun BackupRestoreViewModel.onDocumentPickerUnavailable(tab: BackupRestoreTab) = withOwner {
        val message = "系统文件选择器不可用"
        _uiState.update { if (tab == BackupRestoreTab.IMPORT) it.copy(importError = message) else it.copy(exportError = message) }
    }

internal fun BackupRestoreViewModel.exportToUri(uri: Uri?) = exportToDocument(uri?.toString())

internal fun BackupRestoreViewModel.exportToDocument(documentUri: String?) = useDocument(documentUri) { exporter.exportToDocument(it) }

internal fun BackupRestoreViewModel.selectImportUri(uri: Uri?) = selectImportDocument(uri?.toString())

internal fun BackupRestoreViewModel.selectImportDocument(documentUri: String?) = useDocument(documentUri) { importer.selectImportDocument(it) }

internal fun BackupRestoreViewModel.updateImportPassword(value: String) = withOwner {
        _uiState.update { it.copy(importPassword = value, importError = null) }
    }

internal fun BackupRestoreViewModel.decryptAndPreviewImport() = withOwner { importer.decryptAndPreviewImport() }

internal fun BackupRestoreViewModel.confirmAndRestoreImport() = withOwner { importer.confirmAndRestoreImport() }

internal fun BackupRestoreViewModel.cancelStagedImport() = withOwner { importer.cancelStagedImport() }

internal fun BackupRestoreViewModel.updateWebDavEndpointUrl(value: String) = withOwner { config.updateDraft { it.copy(webDavEndpointUrl = value) } }

internal fun BackupRestoreViewModel.updateWebDavUsername(value: String) = withOwner { config.updateDraft { it.copy(webDavUsername = value) } }

internal fun BackupRestoreViewModel.updateWebDavPassword(value: String) = withOwner { config.updateDraft { it.copy(webDavPassword = value) } }

internal fun BackupRestoreViewModel.updateWebDavPassphrase(value: String) = withOwner { config.updateDraft { it.copy(webDavPassphrase = value) } }

internal fun BackupRestoreViewModel.updateWebDavRemoteFileName(value: String) = withOwner { config.updateDraft { it.copy(webDavRemoteFileName = value) } }

internal fun BackupRestoreViewModel.updateWebDavAutoSyncEnabled(enabled: Boolean) = withOwner { config.updateAutoSyncEnabled(enabled) }

internal fun BackupRestoreViewModel.saveWebDavConfig() = withOwner { config.save() }

internal fun BackupRestoreViewModel.clearWebDavConfig() = withOwner { config.clear() }

internal fun BackupRestoreViewModel.testWebDavConnection() = withOwner { upload.testConnection() }

internal fun BackupRestoreViewModel.pushWebDavBackup() = withOwner { upload.push(forceOverwrite = false) }

internal fun BackupRestoreViewModel.forceOverwriteWebDavBackup() = withOwner { upload.push(forceOverwrite = true) }

internal fun BackupRestoreViewModel.smartMergeWebDavConflict() = withOwner { restore.smartMergeConflict() }

internal fun BackupRestoreViewModel.pullAndPreviewWebDavBackup() = withOwner { restore.pullAndPreview() }

internal fun BackupRestoreViewModel.confirmWebDavRestore() = withOwner { restore.confirmRestore() }

internal fun BackupRestoreViewModel.cancelWebDavPullPreview() = withOwner { restore.cancelPreview() }
