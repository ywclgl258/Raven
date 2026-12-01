package com.raven.app.feature.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class WebDavBackupRestoreController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupRestoreUiState>,
    private val client: WebDavSyncClient?,
    private val summary: WebDavBackupSummary,
) {
    // Decrypted cloud data stays in memory until the user confirms the restore.
    private var cachedPreview: WebDavSyncOutcome.PullPreviewReady? = null

    fun smartMergeConflict() {
        val client = client ?: return
        if (state.value.isWebDavBusy) return
        if (cachedPreview != null) {
            confirmRestore()
            return
        }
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
            when (val pull = client.pullPreview(state.value.toWebDavConfig())) {
                is WebDavSyncOutcome.PullPreviewReady -> applyPreview(client, pull, smartMerge = true)
                is WebDavSyncOutcome.Error -> reportError(pull.message)
                else -> state.update { it.copy(isWebDavBusy = false) }
            }
        }
    }

    /** Downloads and validates the snapshot for an explicit restore confirmation. */
    fun pullAndPreview() {
        val client = client ?: return
        if (state.value.isWebDavBusy) return
        scope.launch {
            state.update {
                it.copy(
                    isWebDavBusy = true,
                    webDavError = null,
                    webDavStatusMessage = null,
                    webDavWarnings = emptyList(),
                    webDavPullPreview = null,
                    webDavRestoreCompleted = null,
                )
            }
            val localSummary = summary.readLocal()
            when (val outcome = client.pullPreview(state.value.toWebDavConfig())) {
                is WebDavSyncOutcome.PullPreviewReady -> {
                    state.update {
                        it.copy(
                            isWebDavBusy = false,
                            webDavLocalSummary = localSummary ?: it.webDavLocalSummary,
                            webDavPullPreview = WebDavPullPreviewState(
                                remoteFileName = outcome.remoteFileName,
                                endpointLabel = outcome.endpointLabel,
                                downloadedBytes = outcome.downloadedBytes,
                                downloadedAtMs = outcome.downloadedAtMs,
                                format = outcome.decoded.format,
                                summary = outcome.summary,
                                warnings = buildImportWarnings(outcome.decoded.format, outcome.summary),
                                localSummary = localSummary,
                            ),
                            webDavStatusMessage = "云端备份已下载并通过校验，确认后才会合并到本机",
                        )
                    }
                    cachedPreview = outcome
                }
                is WebDavSyncOutcome.Error -> reportError(outcome.message)
                else -> state.update { it.copy(isWebDavBusy = false) }
            }
        }
    }

    fun confirmRestore() {
        val client = client ?: return
        val preview = cachedPreview ?: return
        if (state.value.isWebDavBusy) return
        scope.launch {
            state.update { it.copy(isWebDavBusy = true, webDavError = null, webDavWarnings = emptyList()) }
            applyPreview(client, preview, smartMerge = false)
        }
    }

    private suspend fun applyPreview(
        client: WebDavSyncClient,
        preview: WebDavSyncOutcome.PullPreviewReady,
        smartMerge: Boolean,
    ) {
        when (val outcome = client.applyConfirmedPull(preview)) {
            is WebDavSyncOutcome.PullCompleted -> {
                discardPreview()
                val counts = "${outcome.mergedSummary.favoritesCount} 收藏 · ${outcome.mergedSummary.totalHistoryCount} 历史"
                val message = if (smartMerge) "已完成智能合并 ($counts)，冲突已解除" else "已从云端恢复并合并 ($counts)"
                state.update {
                    it.copy(
                        isWebDavBusy = false,
                        webDavLastSyncAt = outcome.syncedAtMs,
                        webDavAutoSyncConflict = !smartMerge && it.webDavAutoSyncConflict,
                        webDavPullPreview = null,
                        webDavRestoreCompleted = RestoreCompletedSummary(preview.decoded.format, outcome.mergedSummary),
                        webDavStatusMessage = message,
                        webDavWarnings = listOfNotNull(outcome.timestampWarning),
                    )
                }
            }
            // A failed merge rolls back and leaves a staged preview available for retry.
            is WebDavSyncOutcome.Error -> reportError(outcome.message)
            else -> state.update { it.copy(isWebDavBusy = false) }
        }
    }

    fun cancelPreview() {
        discardPreview()
        state.update {
            it.copy(
                webDavPullPreview = null,
                webDavStatusMessage = null,
                webDavError = null,
                webDavWarnings = emptyList(),
            )
        }
    }

    fun discardPreview() {
        cachedPreview = null
    }

    private fun reportError(message: String) {
        state.update { it.copy(isWebDavBusy = false, webDavError = message) }
    }
}
