package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class BackupExportController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupRestoreUiState>,
    private val backupDataRepository: BackupDataRepository,
    private val backupCodec: BackupCodec,
    private val backupValidator: BackupValidator,
    private val safBridge: BackupSafBridge,
    private val appInfo: RavenAppInfo,
    private val dispatchers: AppDispatchers,
) {
    fun exportToDocument(documentUri: String?) {
        if (documentUri.isNullOrBlank()) return
        val current = state.value
        if (current.isExporting) return

        if (current.exportPassword.length < BackupCodec.MIN_PASSWORD_LENGTH) {
            state.update { it.copy(exportError = "备份密码至少需要 ${BackupCodec.MIN_PASSWORD_LENGTH} 个字符") }
            safBridge.releaseUriGrant(documentUri)
            return
        }
        if (current.exportPassword != current.exportPasswordConfirm) {
            state.update { it.copy(exportError = "两次输入的密码不一致") }
            safBridge.releaseUriGrant(documentUri)
            return
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val passwordChars = current.exportPassword.toCharArray()
            state.update { it.copy(isExporting = true, exportError = null, exportCompleted = null) }
            try {
                val (summary, wireSize) = withContext(dispatchers.io) {
                    val payload = backupDataRepository.exportPayload(appVersion = appInfo.versionName)
                    val summary = backupValidator.validate(payload)
                    val encrypted = backupCodec.encode(payload, passwordChars)
                    try {
                        ensureActive()
                        safBridge.writeBytes(documentUri, encrypted)
                        summary to encrypted.size
                    } finally {
                        encrypted.fill(0)
                    }
                }
                state.update {
                    it.copy(
                        exportPassword = "",
                        exportPasswordConfirm = "",
                        isExporting = false,
                        exportError = null,
                        exportCompleted = ExportCompletedSummary(summary = summary, encryptedBytes = wireSize),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                state.update { it.copy(isExporting = false, exportError = e.message ?: "导出加密备份失败，请重试") }
            } finally {
                passwordChars.fill('\u0000')
                safBridge.releaseUriGrant(documentUri)
            }
        }
    }
}
