package com.raven.app.feature.settings.lansync

import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.core.security.LanSyncTrustState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Owns the listener, discovery and PIN observation jobs for the settings screen. */
internal class LanSyncScreenSession(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<LanSyncUiState>,
    private val server: LanSyncServer,
    private val discovery: LanSyncDiscoveryBridge,
    private val appVersion: String,
    private val loadTrust: suspend () -> LanSyncTrustState,
    private val onIncomingEvent: (LanSyncIncomingEvent) -> Unit,
) {
    private var discoveryCollectorJob: Job? = null
    private var addressesCollectorJob: Job? = null
    private var pairingCollectorJob: Job? = null
    private var startupJob: Job? = null
    private var active = false

    fun start() {
        if (startupJob?.isActive == true || (active && server.isRunning())) return
        active = true
        startDiscoveryCollectors()
        startupJob = scope.launch {
            state.update { it.copy(isStarting = true, errorMessage = null) }
            try {
                val trust = loadTrust()
                val port = server.start(scope = scope, onIncomingEvent = onIncomingEvent)
                if (state.value.isDiscoverable) startDiscovery(trust.localDeviceId, trust.localDeviceName, port)
                state.update {
                    it.copy(
                        localDeviceId = trust.localDeviceId,
                        localDeviceName = trust.localDeviceName,
                        localFingerprint = LanSyncCrypto.deviceFingerprint(trust.localDeviceId),
                        listeningPort = port,
                        trustedPeers = trust.trustedPeers,
                        isStarting = false,
                    )
                }
                startPairingCollector()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                active = false
                discovery.stop()
                server.stop()
                state.update { it.copy(isStarting = false, errorMessage = e.message ?: "无法启动局域网同步服务") }
            }
        }
    }

    fun stop() {
        active = false
        startupJob?.cancel()
        startupJob = null
        pairingCollectorJob?.cancel()
        pairingCollectorJob = null
        discovery.stop()
        server.stop()
        state.update { it.copy(listeningPort = 0, pairingPin = "", isStarting = false) }
    }

    fun close() {
        stop()
        discoveryCollectorJob?.cancel()
        addressesCollectorJob?.cancel()
    }

    fun setDiscoverable(enabled: Boolean) {
        state.update { it.copy(isDiscoverable = enabled, errorMessage = null) }
        val current = state.value
        if (!active || current.listeningPort <= 0) return
        if (enabled) {
            startDiscovery(current.localDeviceId, current.localDeviceName, current.listeningPort)
        } else {
            discovery.stop()
            state.update { it.copy(discoveredPeers = emptyList()) }
        }
    }

    fun refreshDiscovery() {
        if (!state.value.isDiscoverable) {
            setDiscoverable(true)
            return
        }
        discovery.refreshNow()
        state.update { it.copy(statusMessage = "正在重新扫描局域网内的 Raven 设备…", errorMessage = null) }
    }

    fun rotatePin() {
        if (!server.isRunning()) return
        server.rotatePin()
        state.update { it.copy(statusMessage = "已刷新本机配对码", errorMessage = null) }
    }

    fun refreshIdentity(deviceId: String, deviceName: String) {
        val current = state.value
        if (active && current.isDiscoverable && current.listeningPort > 0) {
            startDiscovery(deviceId, deviceName, current.listeningPort)
        }
    }

    private fun startDiscovery(deviceId: String, deviceName: String, port: Int) {
        discovery.start(scope, deviceId, deviceName, appVersion, port)
    }

    private fun startPairingCollector() {
        pairingCollectorJob?.cancel()
        pairingCollectorJob = scope.launch {
            server.observePairingPin { pin -> state.update { it.copy(pairingPin = pin) } }
        }
    }

    private fun startDiscoveryCollectors() {
        if (discoveryCollectorJob == null) {
            discoveryCollectorJob = scope.launch {
                discovery.peers.collect { rawPeers ->
                    state.update { current ->
                        current.copy(discoveredPeers = annotateDiscoveredPeers(rawPeers, current.trustedPeers))
                    }
                }
            }
        }
        if (addressesCollectorJob == null) {
            addressesCollectorJob = scope.launch {
                discovery.localAddresses.collect { addresses -> state.update { it.copy(localAddresses = addresses) } }
            }
        }
    }
}
