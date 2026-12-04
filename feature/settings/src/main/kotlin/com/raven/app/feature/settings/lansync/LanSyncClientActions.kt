package com.raven.app.feature.settings.lansync

import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.core.security.LanSyncTrustState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Owns outbound sync state, including pending pull confirmation and media selection. */
internal class LanSyncClientActions(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<LanSyncUiState>,
    private val client: LanSyncClient,
    private val loadTrust: suspend () -> LanSyncTrustState,
    private val allowLoopbackForTest: Boolean,
) {
    private var cachedPullPreview: LanSyncOutcome.PullPreviewReady? = null
    private var pendingMediaSelection: CompletableDeferred<Set<String>>? = null

    fun syncWithPeer(peer: DiscoveredLanPeer, pin: String?, rememberDevice: Boolean) {
        if (state.value.isBusy) return
        launchSync(peer.host, peer.port, peer.deviceId, pin, rememberDevice, manual = false)
    }

    fun syncWithManualEndpoint(rawEndpoint: String, pin: String, rememberDevice: Boolean) {
        if (state.value.isBusy) return
        val parsed = LanSyncAddressValidator.parseManualEndpoint(
            raw = rawEndpoint,
            defaultPort = LanSyncConstants.DEFAULT_TCP_PORT,
            allowLoopback = allowLoopbackForTest,
        )
        if (parsed == null) {
            state.update {
                it.copy(errorMessage = "请输入有效的局域网私有 IPv4 地址（例如 192.168.1.25:${LanSyncConstants.DEFAULT_TCP_PORT}）")
            }
            return
        }
        launchSync(parsed.first, parsed.second, null, pin, rememberDevice, manual = true)
    }

    fun syncWithQrPairingUri(rawUri: String, rememberDevice: Boolean): Boolean {
        if (state.value.isBusy) return false
        val payload = LanSyncQrCodec.decode(rawUri, allowLoopback = allowLoopbackForTest)
        if (payload == null) {
            state.update { it.copy(errorMessage = "配对二维码无效或版本不兼容，请使用对端新生成的二维码") }
            return false
        }
        val fingerprint = LanSyncCrypto.deviceFingerprint(payload.deviceId)
        launchSync(
            payload.host,
            payload.port,
            payload.deviceId,
            payload.pin,
            rememberDevice,
            manual = true,
            startStatus = "已识别配对二维码（指纹 $fingerprint），正在建立加密连接…",
        )
        return true
    }

    fun confirmPullPreview() {
        val preview = cachedPullPreview ?: return
        if (state.value.isBusy) return
        scope.launch {
            state.update { it.copy(isManualSyncing = true, errorMessage = null) }
            try {
                val completed = client.applyConfirmedPull(preview)
                cachedPullPreview = null
                val trust = loadTrust()
                state.update {
                    it.withRefreshedTrust(trust).copy(
                        isManualSyncing = false,
                        pullPreview = null,
                        statusMessage = formatSyncSuccess(completed),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                state.update {
                    it.copy(isManualSyncing = false, errorMessage = e.message ?: "应用远端快照失败，本地数据已完整回滚")
                }
            }
        }
    }

    fun cancelPullPreview() {
        cachedPullPreview = null
        state.update { it.copy(pullPreview = null, statusMessage = "已取消拉取合并，本机数据未修改") }
    }

    fun confirmMediaSelection(offerIds: Set<String>) {
        pendingMediaSelection?.complete(offerIds)
    }

    fun cancelMediaSelection() = confirmMediaSelection(emptySet())

    private fun launchSync(
        host: String,
        port: Int,
        expectedDeviceId: String?,
        pin: String?,
        rememberDevice: Boolean,
        manual: Boolean,
        startStatus: String? = null,
    ) {
        val mode = state.value.selectedSyncMode
        scope.launch {
            state.update {
                it.copy(
                    syncingPeerId = if (manual) it.syncingPeerId else expectedDeviceId,
                    isManualSyncing = manual || it.isManualSyncing,
                    errorMessage = null,
                    statusMessage = startStatus,
                    pullPreview = null,
                )
            }
            cachedPullPreview = null
            try {
                val outcome = sync(mode, host, port, expectedDeviceId, pin, rememberDevice)
                val trust = loadTrust()
                applyOutcome(outcome, trust, manual)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                state.update {
                    it.afterSync(manual).copy(errorMessage = e.message ?: "局域网同步失败，请检查配对码与网络连接")
                }
            }
        }
    }

    private suspend fun sync(
        mode: LanSyncMode,
        host: String,
        port: Int,
        expectedDeviceId: String?,
        pin: String?,
        rememberDevice: Boolean,
    ): LanSyncOutcome = when (mode) {
        LanSyncMode.TWO_WAY -> client.syncTwoWay(host, port, expectedDeviceId, pin, rememberDevice)
        LanSyncMode.PUSH -> client.pushSnapshot(host, port, expectedDeviceId, pin, rememberDevice)
        LanSyncMode.PULL -> client.pullPreview(host, port, expectedDeviceId, pin, rememberDevice)
        LanSyncMode.MEDIA_TRANSFER -> client.receiveMedia(host, port, expectedDeviceId, pin, rememberDevice, ::selectMedia)
    }

    private suspend fun selectMedia(offers: List<LanMediaOffer>): Set<String> {
        val selection = CompletableDeferred<Set<String>>()
        pendingMediaSelection = selection
        state.update { it.copy(mediaOffers = offers, mediaSelectionPending = true, errorMessage = null) }
        return try {
            selection.await()
        } finally {
            pendingMediaSelection = null
            state.update { it.copy(mediaOffers = emptyList(), mediaSelectionPending = false) }
        }
    }

    private fun applyOutcome(outcome: LanSyncOutcome, trust: LanSyncTrustState, manual: Boolean) {
        if (outcome is LanSyncOutcome.PullPreviewReady) cachedPullPreview = outcome
        state.update { current ->
            val updated = current.withRefreshedTrust(trust).afterSync(manual)
            when (outcome) {
                is LanSyncOutcome.Completed -> updated.copy(statusMessage = formatSyncSuccess(outcome))
                is LanSyncOutcome.PullPreviewReady -> updated.copy(
                    pullPreview = outcome.toUiPreview(),
                    statusMessage = "已解密来自 ${outcome.peerDeviceName} 的快照，确认后才会合并到本机",
                )
                is LanSyncOutcome.MediaReceived -> updated.copy(
                    statusMessage = if (outcome.count > 0) {
                        "已接收 ${outcome.count} 个离线媒体，可在下载页直接打开"
                    } else {
                        "未选择任何离线媒体"
                    },
                )
            }
        }
    }

    private fun LanSyncUiState.afterSync(manual: Boolean): LanSyncUiState =
        if (manual) copy(isManualSyncing = false) else copy(syncingPeerId = null)
}
