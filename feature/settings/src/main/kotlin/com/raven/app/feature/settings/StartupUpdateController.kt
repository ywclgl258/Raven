package com.raven.app.feature.settings

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StartupUpdateState(
    val currentVersion: String,
    val update: UpdateUiState.Available,
    val history: ReleaseHistory,
    val loadingHistory: Boolean = !history.complete,
)

/** Process-scoped so rotating, locking or leaving the app does not lose an active download. */
class StartupUpdateController(
    private val scope: CoroutineScope,
    private val updater: RavenUpdater,
) {
    private val prompt = MutableStateFlow<StartupUpdateState?>(null)
    val state = prompt.asStateFlow()
    private var historyJob: Job? = null
    private var downloadJob: Job? = null

    suspend fun check(autoUpdateEnabled: Boolean): UpdateCheckOutcome {
        if (!updater.shouldRunAutoCheck(autoUpdateEnabled)) return UpdateCheckOutcome.Throttled
        val outcome = updater.checkForUpdate(manual = false)
        if (outcome is UpdateCheckOutcome.UpdateAvailable) {
            val release = outcome.release
            // A verified cache changes the button label, but never starts installation without a tap.
            prompt.value = StartupUpdateState(
                currentVersion = updater.currentVersion,
                update = UpdateUiState.Available(release, readyApk = null),
                history = release.history,
            )
            if (!release.history.complete) loadHistory()
        }
        return outcome
    }

    fun loadHistory() {
        val current = prompt.value ?: return
        if (historyJob?.isActive == true) return
        prompt.update { it?.copy(loadingHistory = true) }
        historyJob = scope.launch {
            val history = updater.releaseHistory(current.update.release, current.history)
            prompt.update { it?.copy(history = history, loadingHistory = false) }
        }
    }

    fun downloadAndInstall() {
        val current = prompt.value?.update ?: return
        if (current.isDownloading || current.readyApk != null) return
        downloadJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            updater.downloadUpdate(current) { next -> prompt.update { it?.copy(update = next) } }
        }
    }

    fun takePendingInstall(): File? {
        val current = prompt.getAndUpdate { state -> state?.takeIf { it.update.readyApk == null } }
        val apk = current?.update?.readyApk ?: return null
        historyJob?.cancel()
        return apk
    }

    fun dismiss() {
        prompt.value = null
        historyJob?.cancel()
        downloadJob?.cancel()
    }
}
