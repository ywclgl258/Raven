package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupFormat
import com.raven.app.core.security.BackupSummary
import com.raven.app.core.security.PreparedBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class BackupImportController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupRestoreUiState>,
    private val backupDataRepository: BackupDataRepository,
    private val backupCodec: BackupCodec,
    private val safBridge: BackupSafBridge,
    private val appInfo: RavenAppInfo,
    private val dispatchers: AppDispatchers,
) {
    private var stagedImportUri: String? = null
    private var stagedImportBytes: ByteArray? = null
    private var stagedDecodedBackup: PreparedBackup? = null
    private var importGeneration = 0L
    private var decryptJob: Job? = null

    fun selectImportDocument(documentUri: String?) {
        if (documentUri.isNullOrBlank() || state.value.isRestoring) return
        releaseStagedImport()
        val generation = importGeneration
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            state.update {
                it.copy(
                    activeTab = BackupRestoreTab.IMPORT,
                    isDecrypting = true,
                    importError = null,
                    importPreview = null,
                    restoreCompleted = null,
                )
            }
            try {
                val rawBytes = withContext(dispatchers.io) {
                    safBridge.readBytes(documentUri, BackupRestoreViewModel.MAX_BACKUP_WIRE_BYTES)
                }
                if (generation != importGeneration) {
                    rawBytes.fill(0)
                    safBridge.releaseUriGrant(documentUri)
                    return@launch
                }
                val detected = backupCodec.detectFormat(rawBytes)
                if (detected == null) {
                    rawBytes.fill(0)
                    safBridge.releaseUriGrant(documentUri)
                    reportReadError("所选文件不是受支持的 Raven 或 R34V 加密备份")
                    return@launch
                }

                stagedImportUri = documentUri
                stagedImportBytes = rawBytes
                state.update {
                    it.copy(
                        hasSelectedImportFile = true,
                        detectedImportFormat = detected,
                        importFileSizeBytes = rawBytes.size,
                        importPassword = "",
                        isDecrypting = false,
                        importPreview = null,
                        importError = null,
                    )
                }
            } catch (ce: CancellationException) {
                safBridge.releaseUriGrant(documentUri)
                throw ce
            } catch (e: Exception) {
                safBridge.releaseUriGrant(documentUri)
                if (generation == importGeneration) {
                    reportReadError(e.message ?: "读取备份文件失败")
                }
            }
        }
    }

    private fun reportReadError(message: String) {
        state.update {
            it.copy(
                hasSelectedImportFile = false,
                detectedImportFormat = null,
                importFileSizeBytes = 0,
                isDecrypting = false,
                importError = message,
            )
        }
    }

    fun decryptAndPreviewImport() {
        val current = state.value
        val wireBytes = stagedImportBytes
        if (wireBytes == null || current.isDecrypting || current.isRestoring) return
        if (current.importPassword.isEmpty()) {
            state.update { it.copy(importError = "请输入备份解密密码") }
            return
        }

        val passwordChars = current.importPassword.toCharArray()
        val generation = importGeneration
        decryptJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var pending: PreparedBackup? = null
            try {
                if (generation != importGeneration) return@launch
                state.update { it.copy(isDecrypting = true, importError = null) }
                val decoded = withContext(dispatchers.default) {
                    backupCodec.prepareImport(wireBytes, passwordChars, backupDataRepository.supportsNativeRestore)
                        .also { pending = it }
                }
                if (generation != importGeneration || stagedImportBytes !== wireBytes) return@launch
                stagedDecodedBackup?.close()
                stagedDecodedBackup = decoded
                pending = null
                wireBytes.fill(0)
                stagedImportBytes = null
                val warnings = buildImportWarnings(decoded.format, decoded.summary)
                state.update {
                    it.copy(
                        isDecrypting = false,
                        importPassword = "",
                        importError = null,
                        importPreview = ImportPreviewState(decoded.format, decoded.summary, warnings),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (generation == importGeneration) {
                    state.update { it.copy(isDecrypting = false, importError = e.message ?: "解密或校验失败，请确认密码是否正确") }
                }
            } finally {
                passwordChars.fill('\u0000')
                // withContext may discard a completed result if the user picked a different file.
                pending?.close()
            }
        }
    }

    fun confirmAndRestoreImport() {
        val decoded = stagedDecodedBackup ?: return
        if (state.value.isRestoring) return

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            state.update { it.copy(isRestoring = true, importError = null) }
            try {
                val mergedSummary = withContext(dispatchers.io) {
                    backupDataRepository.applyPrepared(decoded, appInfo.versionName)
                }
                releaseStagedImport()
                state.update {
                    it.copy(
                        hasSelectedImportFile = false,
                        detectedImportFormat = null,
                        importFileSizeBytes = 0,
                        importPassword = "",
                        importPreview = null,
                        isRestoring = false,
                        importError = null,
                        restoreCompleted = RestoreCompletedSummary(decoded.format, mergedSummary),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                // The settings journal may already be committed. Preserve the repository's error.
                releaseStagedImport()
                state.update {
                    it.copy(
                        hasSelectedImportFile = false,
                        detectedImportFormat = null,
                        importFileSizeBytes = 0,
                        importPreview = null,
                        isRestoring = false,
                        importError = e.message ?: "恢复合并失败，已完整回滚本地数据",
                    )
                }
            }
        }
    }

    fun cancelStagedImport() {
        releaseStagedImport()
        state.update {
            it.copy(
                hasSelectedImportFile = false,
                detectedImportFormat = null,
                importFileSizeBytes = 0,
                importPassword = "",
                importPreview = null,
                importError = null,
            )
        }
    }

    fun releaseStagedImport() {
        importGeneration += 1L
        decryptJob?.cancel()
        decryptJob = null
        stagedImportBytes?.fill(0)
        stagedImportBytes = null
        stagedDecodedBackup?.close()
        stagedDecodedBackup = null
        val uri = stagedImportUri
        stagedImportUri = null
        if (uri != null) {
            safBridge.releaseUriGrant(uri)
        }
    }
}

internal suspend fun BackupDataRepository.applyPrepared(backup: PreparedBackup, appVersion: String) =
    backup.source?.let { applyBackup(it, appVersion) } ?: applyBackup(backup.payload, appVersion)

internal fun buildImportWarnings(format: BackupFormat, summary: BackupSummary): List<String> = buildList {
    if (format == BackupFormat.LEGACY_R34V_V1) {
        add("检测到旧版 R34V (R34VBK01) 加密备份，已无损转换为渡鸦 Raven 数据结构（含稍后看片单与本地索引映射）。")
    }
    if (summary.retiredSiteIdsPresent.isNotEmpty()) {
        val retiredLabels = summary.retiredSiteIdsPresent.joinToString("、") { it.value }
        add("备份包含已退役站点历史记录（$retiredLabels），将以只读历史条目完整保留。")
    }
    add("观看和阅读进度保留较新记录，收藏、书签、订阅和屏蔽词去重合并。恢复不会覆盖站点登录凭据或本地媒体文件。")
}
