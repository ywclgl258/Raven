package com.raven.app.feature.settings

import com.raven.app.core.database.model.BackupSummary as DatabaseBackupSummary
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupFormat
import com.raven.app.core.security.BackupSummary as SecurityBackupSummary
import com.raven.app.core.security.WebDavConfig

enum class BackupRestoreTab {
    EXPORT,
    IMPORT,
    WEBDAV,
}

data class ExportCompletedSummary(
    val summary: SecurityBackupSummary,
    val encryptedBytes: Int,
)

data class ImportPreviewState(
    val format: BackupFormat,
    val summary: SecurityBackupSummary,
    val warnings: List<String>,
)

data class RestoreCompletedSummary(
    val format: BackupFormat,
    val mergedSummary: DatabaseBackupSummary,
)

/**
 * Staged cloud snapshot. Mirrors [ImportPreviewState] so a WebDAV pull shows the same
 * counts, warnings and explicit-confirm gate as a local file restore.
 */
data class WebDavPullPreviewState(
    val remoteFileName: String,
    val endpointLabel: String,
    val downloadedBytes: Int,
    val downloadedAtMs: Long,
    val format: BackupFormat,
    val summary: SecurityBackupSummary,
    val warnings: List<String>,
    val localSummary: SecurityBackupSummary? = null,
)

data class BackupRestoreUiState(
    val activeTab: BackupRestoreTab = BackupRestoreTab.EXPORT,
    // Export inputs & result
    val exportPassword: String = "",
    val exportPasswordConfirm: String = "",
    val isExporting: Boolean = false,
    val exportError: String? = null,
    val exportCompleted: ExportCompletedSummary? = null,
    // Import inputs, staged preview, & result
    val hasSelectedImportFile: Boolean = false,
    val detectedImportFormat: BackupFormat? = null,
    val importFileSizeBytes: Int = 0,
    val importPassword: String = "",
    val isDecrypting: Boolean = false,
    val importPreview: ImportPreviewState? = null,
    val isRestoring: Boolean = false,
    val importError: String? = null,
    val restoreCompleted: RestoreCompletedSummary? = null,
    // WebDAV Cloud Sync
    val webDavEndpointUrl: String = "",
    val webDavUsername: String = "",
    val webDavPassword: String = "",
    val webDavPassphrase: String = "",
    val webDavRemoteFileName: String = WebDavConfig.DEFAULT_REMOTE_FILE_NAME,
    val webDavAutoSyncEnabled: Boolean = false,
    val webDavSaved: Boolean = false,
    val webDavHasUnsavedChanges: Boolean = false,
    val webDavLastSyncAt: Long = 0L,
    val webDavAutoSyncConflict: Boolean = false,
    val webDavAutoSyncRetryAfter: Long = 0L,
    val webDavLocalSummary: SecurityBackupSummary? = null,
    val isWebDavBusy: Boolean = false,
    val webDavStatusMessage: String? = null,
    val webDavError: String? = null,
    val webDavPullPreview: WebDavPullPreviewState? = null,
    val webDavRestoreCompleted: RestoreCompletedSummary? = null,
    /** Non-fatal notices (e.g. cloud op succeeded but the local timestamp write failed). */
    val webDavWarnings: List<String> = emptyList(),
    internal val ownerSessionRevision: Long? = 0L,
) {
    internal val allowsOwnerAccess: Boolean get() = ownerSessionRevision != null

    val exportPasswordValidationError: String?
        get() {
            if (exportPassword.isEmpty()) return null
            if (exportPassword.length < BackupCodec.MIN_PASSWORD_LENGTH) {
                return "密码至少需要 ${BackupCodec.MIN_PASSWORD_LENGTH} 个字符"
            }
            if (exportPasswordConfirm.isNotEmpty() && exportPassword != exportPasswordConfirm) {
                return "两次输入的密码不一致"
            }
            return null
        }

    val canStartExport: Boolean
        get() = !isExporting &&
            exportPassword.length >= BackupCodec.MIN_PASSWORD_LENGTH &&
            exportPassword == exportPasswordConfirm

    val canDecryptImport: Boolean
        get() = hasSelectedImportFile &&
            detectedImportFormat != null &&
            importPassword.isNotEmpty() &&
            !isDecrypting &&
            !isRestoring
}
