package com.raven.app.feature.settings

import kotlinx.coroutines.CancellationException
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
                    auxState.update {
                        it.copy(
                            updateState = UpdateUiState.Available(
                                release = outcome.release,
                                readyApk = outcome.release.cachedApk,
                            ),
                        )
                    }
                }
                is UpdateCheckOutcome.UpToDate -> {
                    auxState.update {
                        it.copy(
                            updateState = UpdateUiState.UpToDate(outcome.latestTag),
                            feedbackMessage = if (manual) "当前已是最新版本 (${outcome.currentVersion})" else it.feedbackMessage,
                        )
                    }
                }
                is UpdateCheckOutcome.DebugBuildSkipped -> {
                    auxState.update {
                        it.copy(
                            updateState = UpdateUiState.DebugSkipped(outcome.message),
                            feedbackMessage = if (manual) outcome.message else it.feedbackMessage,
                        )
                    }
                }
                UpdateCheckOutcome.Throttled -> {
                    auxState.update { it.copy(updateState = UpdateUiState.Idle) }
                }
                is UpdateCheckOutcome.Error -> {
                    auxState.update {
                        it.copy(
                            updateState = UpdateUiState.Error(outcome.message),
                            feedbackMessage = if (manual) outcome.message else it.feedbackMessage,
                        )
                    }
                }
            }
        }
    }

    fun downloadAvailableUpdate() {
        val current = auxState.value.updateState as? UpdateUiState.Available ?: return
        if (current.isDownloading) return
        val release = current.release
        updateJob?.cancel()
        updateJob = scope.launch {
            auxState.update {
                it.copy(
                    updateState = current.copy(
                        isDownloading = true,
                        downloadProgress = UpdateDownloadProgress(0L, release.asset.sizeBytes),
                        downloadError = null,
                    ),
                )
            }
            try {
                val verifiedFile = ravenUpdater.downloadAndVerify(release) { progress ->
                    auxState.update { state ->
                        val active = state.updateState as? UpdateUiState.Available ?: return@update state
                        state.copy(updateState = active.copy(downloadProgress = progress))
                    }
                }
                auxState.update { state ->
                    val active = state.updateState as? UpdateUiState.Available ?: return@update state
                    state.copy(
                        updateState = active.copy(
                            isDownloading = false,
                            downloadProgress = UpdateDownloadProgress(release.asset.sizeBytes, release.asset.sizeBytes),
                            readyApk = verifiedFile,
                            downloadError = null,
                        ),
                        feedbackMessage = "更新包 ${release.tagName} 已下载并通过签名校验",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                auxState.update { state ->
                    val active = state.updateState as? UpdateUiState.Available ?: return@update state
                    state.copy(
                        updateState = active.copy(
                            isDownloading = false,
                            downloadError = e.message ?: "更新包下载或校验失败",
                        ),
                    )
                }
            }
        }
    }

    fun dismissUpdateSheet() {
        val current = auxState.value.updateState
        val wasDownloading = current is UpdateUiState.Available && current.isDownloading
        if (wasDownloading) updateJob?.cancel()
        auxState.update {
            it.copy(
                updateState = UpdateUiState.Idle,
                // 取消必须留下痕迹，否则用户会以为下载仍在后台继续。
                feedbackMessage = if (wasDownloading) "已取消更新下载" else it.feedbackMessage,
            )
        }
    }
}
