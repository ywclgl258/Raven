package com.raven.app.feature.settings

import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class SettingsUpdateController(
    private val scope: CoroutineScope,
    private val auxState: MutableStateFlow<SettingsAuxState>,
    private val ravenUpdater: RavenUpdater,
) {
    private var updateJob: Job? = null

    fun checkForUpdates(manual: Boolean) {
        updateJob?.cancel()
        updateJob = scope.launch {
            auxState.update { it.copy(updateState = UpdateUiState.Checking) }
            when (val outcome = ravenUpdater.checkForUpdate(manual = manual)) {
                is UpdateCheckOutcome.UpdateAvailable -> {
                    auxState.update { it.copy(updateState = UpdateUiState.Available(outcome.release)) }
                }
                is UpdateCheckOutcome.UpToDate -> {
                    auxState.update {
                        it.copy(
                            updateState = UpdateUiState.UpToDate(outcome.latestTag),
                        ).withFeedback(if (manual) "当前已是最新版本 (${outcome.currentVersion})" else null)
                    }
                }
                is UpdateCheckOutcome.DebugBuildSkipped -> {
                    auxState.update {
                        it.copy(
                            updateState = UpdateUiState.DebugSkipped(outcome.message),
                        ).withFeedback(outcome.message.takeIf { manual })
                    }
                }
                UpdateCheckOutcome.Throttled -> {
                    auxState.update { it.copy(updateState = UpdateUiState.Idle) }
                }
                is UpdateCheckOutcome.Error -> {
                    auxState.update {
                        it.copy(
                            updateState = UpdateUiState.Error(outcome.message),
                        ).withFeedback(outcome.message.takeIf { manual })
                    }
                }
            }
        }
    }

    fun downloadAvailableUpdate() {
        val current = auxState.value.updateState as? UpdateUiState.Available ?: return
        if (current.isDownloading) return
        updateJob?.cancel()
        updateJob = scope.launch {
            ravenUpdater.downloadUpdate(current) { next ->
                auxState.update { state ->
                    if (state.updateState !is UpdateUiState.Available) return@update state
                    val feedback = next.readyApk?.let { "更新包 ${next.release.tagName} 已下载并通过签名校验" }
                    state.copy(updateState = next).withFeedback(feedback)
                }
            }
        }
    }

    fun dismissUpdateSheet() {
        val current = auxState.value.updateState
        val wasDownloading = current is UpdateUiState.Available && current.isDownloading
        if (wasDownloading) updateJob?.cancel()
        auxState.update {
            it.copy(updateState = UpdateUiState.Idle).withFeedback("已取消更新下载".takeIf { wasDownloading })
        }
    }
}

internal suspend fun RavenUpdater.downloadUpdate(
    current: UpdateUiState.Available,
    onChange: (UpdateUiState.Available) -> Unit,
) {
    val release = current.release
    val size = release.asset.sizeBytes
    val downloading = current.copy(
        isDownloading = true,
        downloadProgress = UpdateDownloadProgress(0L, size),
        readyApk = null,
        downloadError = null,
    )
    onChange(downloading)
    val result = suspendRunCatching {
        downloadAndVerify(release) { onChange(downloading.copy(downloadProgress = it)) }
    }
    onChange(
        result.fold(
            onSuccess = { current.copy(readyApk = it, downloadProgress = UpdateDownloadProgress(size, size), downloadError = null) },
            onFailure = { current.copy(readyApk = null, downloadError = it.message ?: "更新包下载或校验失败") },
        ),
    )
}
