package com.raven.app.feature.settings.lansync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.core.security.LanSyncTrustState
import com.raven.app.core.security.LanSyncTrustStore
import com.raven.app.feature.settings.RavenAppInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LanSyncViewModel(
    server: LanSyncServer,
    client: LanSyncClient,
    discoveryBridge: LanSyncDiscoveryBridge,
    private val trustStore: LanSyncTrustStore,
    appInfo: RavenAppInfo,
    private val dispatchers: AppDispatchers,
    private val defaultDeviceName: String = LanSyncTrustStore.DEFAULT_DEVICE_NAME,
    allowLoopbackForTest: Boolean = false,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LanSyncUiState())
    val uiState: StateFlow<LanSyncUiState> = _uiState.asStateFlow()

    private val session = LanSyncScreenSession(
        scope = viewModelScope,
        state = _uiState,
        server = server,
        discovery = discoveryBridge,
        appVersion = appInfo.versionName,
        loadTrust = ::loadTrust,
        onIncomingEvent = ::handleIncomingServerEvent,
    )
    private val clientActions = LanSyncClientActions(viewModelScope, _uiState, client, ::loadTrust, allowLoopbackForTest)

    init {
        viewModelScope.launch {
            val state = loadTrust()
            _uiState.update {
                it.copy(
                    localDeviceId = state.localDeviceId,
                    localDeviceName = state.localDeviceName,
                    localFingerprint = LanSyncCrypto.deviceFingerprint(state.localDeviceId),
                    trustedPeers = state.trustedPeers,
                )
            }
        }
    }

    fun startSession() = session.start()

    fun stopSession() = session.stop()

    fun setDiscoverable(enabled: Boolean) = session.setDiscoverable(enabled)

    fun refreshDiscovery() = session.refreshDiscovery()

    fun regeneratePairingPin() = session.rotatePin()

    fun updateLocalDeviceName(rawName: String) {
        viewModelScope.launch {
            try {
                val updated = withContext(dispatchers.io) { trustStore.updateLocalDeviceName(rawName) }
                _uiState.update {
                    it.copy(
                        localDeviceName = updated.localDeviceName,
                        statusMessage = "本机名称已更新为 ${updated.localDeviceName}",
                        errorMessage = null,
                    )
                }
                session.refreshIdentity(updated.localDeviceId, updated.localDeviceName)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "更新设备名称失败") }
            }
        }
    }

    fun selectSyncMode(mode: LanSyncMode) {
        _uiState.update { it.copy(selectedSyncMode = mode, errorMessage = null) }
    }

    fun confirmMediaSelection(offerIds: Set<String>) = clientActions.confirmMediaSelection(offerIds)

    fun cancelMediaSelection() = clientActions.cancelMediaSelection()

    fun syncWithPeer(peer: DiscoveredLanPeer, pin: String? = null, rememberDevice: Boolean = true) =
        clientActions.syncWithPeer(peer, pin, rememberDevice)

    fun syncWithManualEndpoint(rawEndpoint: String, pin: String, rememberDevice: Boolean = true) =
        clientActions.syncWithManualEndpoint(rawEndpoint, pin, rememberDevice)

    fun syncWithQrPairingUri(rawUri: String, rememberDevice: Boolean = true): Boolean =
        clientActions.syncWithQrPairingUri(rawUri, rememberDevice)

    fun reportQrDecodeError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun confirmPullPreview() = clientActions.confirmPullPreview()

    fun cancelPullPreview() = clientActions.cancelPullPreview()

    fun removeTrustedPeer(deviceId: String) {
        viewModelScope.launch {
            try {
                val updated = withContext(dispatchers.io) { trustStore.removeTrustedPeer(deviceId) }
                _uiState.update {
                    it.withRefreshedTrust(updated).copy(
                        statusMessage = "已取消对该设备的信任，下次同步需重新输入配对码",
                        errorMessage = null,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "移除信任设备失败") }
            }
        }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    override fun onCleared() = session.close()

    private suspend fun loadTrust(): LanSyncTrustState = withContext(dispatchers.io) {
        trustStore.loadOrCreate(defaultDeviceName)
    }

    private fun handleIncomingServerEvent(event: LanSyncIncomingEvent) {
        viewModelScope.launch {
            val trust = withContext(dispatchers.io) {
                runCatching { trustStore.loadOrCreate(defaultDeviceName) }.getOrNull()
            }
            val message = formatIncomingSync(event)
            _uiState.update { state ->
                val base = if (trust != null) state.withRefreshedTrust(trust) else state
                base.copy(incomingEvents = (listOf(event) + state.incomingEvents).take(5), statusMessage = message)
            }
        }
    }
}
