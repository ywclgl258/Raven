@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import androidx.media3.exoplayer.scheduler.Requirements
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.network.NetworkMonitor
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Snapshot of unified download network policy for video, galleries and file downloads.
 */
data class DownloadNetworkPolicy(
    val isAllowed: Boolean = true,
    val unmeteredOnly: Boolean = false,
    val isMetered: Boolean = false,
    val isConnected: Boolean = true,
) {
    fun toMedia3Requirements(): Requirements =
        Requirements(if (unmeteredOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)
}

/**
 * Synchronizes [NetworkMonitor.connectivity] and
 * [SettingsDataStore.settings] `downloadUnmeteredOnly` across all download engines
 * without ever overriding manual pause state.
 */
class DownloadPolicyController(
    private val networkMonitor: NetworkMonitor,
    private val settingsDataStore: SettingsDataStore,
    private val applicationScope: CoroutineScope,
    private val applyVideoRequirements: (Requirements) -> Unit,
    private val onGalleryPolicyChanged: suspend (allowed: Boolean) -> Unit,
) {
    private val started = AtomicBoolean(false)
    private var collectorJob: Job? = null
    private val initialPolicy = CompletableDeferred<Unit>()

    private val _policy = MutableStateFlow(networkMonitor.connectivity.value.let { network ->
        DownloadNetworkPolicy(isAllowed = false, isConnected = network.isConnected, isMetered = network.isMetered)
    })
    val policy: StateFlow<DownloadNetworkPolicy> = _policy.asStateFlow()

    val isNetworkAllowed: Boolean
        get() = initialPolicy.isCompleted && currentPolicy().isAllowed

    // A network change can reach a running transfer before the combined flow observes it.
    // Reuse the last Rust decision on the hot path and re-evaluate only changed facts.
    private fun currentPolicy(): DownloadNetworkPolicy {
        val policy = _policy.value
        val network = networkMonitor.connectivity.value
        if (policy.isConnected == network.isConnected && policy.isMetered == network.isMetered) return policy
        return evaluate(network.isConnected, network.isMetered, policy.unmeteredOnly)
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        collectorJob = applicationScope.launch {
            combine(
                networkMonitor.connectivity,
                settingsDataStore.settings.map { it.downloadUnmeteredOnly }.distinctUntilChanged(),
            ) { network, unmeteredOnly ->
                evaluate(
                    isConnected = network.isConnected,
                    isMetered = network.isMetered,
                    unmeteredOnly = unmeteredOnly,
                )
            }
                .distinctUntilChanged()
                .collect { nextPolicy ->
                    _policy.value = nextPolicy
                    initialPolicy.complete(Unit)
                    try {
                        applyVideoRequirements(nextPolicy.toMedia3Requirements())
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        RavenLog.w("DownloadPolicy", "Unable to apply video requirements", failure)
                    }
                    try {
                        onGalleryPolicyChanged(nextPolicy.isAllowed)
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        RavenLog.w("DownloadPolicy", "Unable to apply gallery network policy", failure)
                    }
                }
        }
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        collectorJob?.cancel()
        collectorJob = null
    }

    /** Disk recovery can outlast the first network. Resume against the current policy. */
    suspend fun awaitInitialPolicy(): DownloadNetworkPolicy {
        initialPolicy.await()
        return currentPolicy()
    }

    suspend fun setUnmeteredOnly(enabled: Boolean) {
        settingsDataStore.downloads.setDownloadUnmeteredOnly(enabled)
    }

    companion object {
        fun evaluate(
            isConnected: Boolean,
            isMetered: Boolean,
            unmeteredOnly: Boolean,
        ): DownloadNetworkPolicy = DownloadNetworkPolicy(
            isAllowed = checkNotNull(RustParsers.request(727, {
                text("DOWNLOAD_NETWORK")
                flag(isConnected)
                flag(isMetered)
                flag(unmeteredOnly)
            }) { flag() }) { "Rust download network policy (op 727) unavailable" },
            unmeteredOnly = unmeteredOnly,
            isMetered = isMetered,
            isConnected = isConnected,
        )
    }
}
