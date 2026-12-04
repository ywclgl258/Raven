package com.raven.app.feature.settings.lansync

import com.raven.app.core.security.BackupSummary as SecurityBackupSummary
import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.core.security.LanSyncTrustState
import com.raven.app.core.security.LanSyncTrustStore
import com.raven.app.core.security.TrustedLanPeer

data class LanSyncPullPreviewUi(
    val peerDeviceId: String,
    val peerDeviceName: String,
    val peerEndpoint: String,
    val peerAppVersion: String,
    val fetchedAtMs: Long,
    val summary: SecurityBackupSummary,
    val warnings: List<String>,
    val diffText: String,
)

data class LanSyncUiState(
    val localDeviceId: String = "",
    val localDeviceName: String = LanSyncTrustStore.DEFAULT_DEVICE_NAME,
    val localFingerprint: String = "",
    val localAddresses: List<String> = emptyList(),
    val listeningPort: Int = 0,
    val pairingPin: String = "",
    val isDiscoverable: Boolean = true,
    val isStarting: Boolean = false,
    val discoveredPeers: List<DiscoveredLanPeer> = emptyList(),
    val trustedPeers: List<TrustedLanPeer> = emptyList(),
    val selectedSyncMode: LanSyncMode = LanSyncMode.TWO_WAY,
    val syncingPeerId: String? = null,
    val isManualSyncing: Boolean = false,
    val pullPreview: LanSyncPullPreviewUi? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val mediaOffers: List<LanMediaOffer> = emptyList(),
    val mediaSelectionPending: Boolean = false,
    val incomingEvents: List<LanSyncIncomingEvent> = emptyList(),
) {
    val isBusy: Boolean get() = syncingPeerId != null || isManualSyncing

    val pairingQrUri: String?
        get() {
            val host = localAddresses.firstOrNull() ?: return null
            if (listeningPort !in 1024..65535) return null
            if (!LanSyncCrypto.isPairingPin(pairingPin) || !isValidLanDeviceId(localDeviceId)) return null
            return runCatching {
                LanSyncQrCodec.encode(
                    LanSyncQrPayload(host = host, port = listeningPort, pin = pairingPin, deviceId = localDeviceId),
                )
            }.getOrNull()
        }
}

internal fun LanSyncUiState.withRefreshedTrust(trust: LanSyncTrustState): LanSyncUiState = copy(
    trustedPeers = trust.trustedPeers,
    discoveredPeers = annotateDiscoveredPeers(discoveredPeers, trust.trustedPeers),
)

internal fun annotateDiscoveredPeers(
    peers: List<DiscoveredLanPeer>,
    trustedPeers: List<TrustedLanPeer>,
): List<DiscoveredLanPeer> {
    val trustedById = trustedPeers.associateBy { it.deviceId }
    return peers.map { peer ->
        val trusted = trustedById[peer.deviceId]
        peer.copy(isTrusted = trusted != null, lastSyncedAtMs = trusted?.lastSyncedAtMs ?: 0L)
    }
}

internal fun LanSyncOutcome.PullPreviewReady.toUiPreview(): LanSyncPullPreviewUi = LanSyncPullPreviewUi(
    peerDeviceId = peerDeviceId,
    peerDeviceName = peerDeviceName,
    peerEndpoint = "$peerHost:$peerPort",
    peerAppVersion = peerAppVersion,
    fetchedAtMs = fetchedAtMs,
    summary = summary,
    warnings = warnings,
    diffText = diffStats.displayText,
)

private val completionLabels = mapOf(
    LanSyncMode.TWO_WAY to "双向合并完成",
    LanSyncMode.PUSH to "已加密推送到对端",
    LanSyncMode.PULL to "拉取合并完成",
    LanSyncMode.MEDIA_TRANSFER to "离线媒体传输完成",
)

internal fun formatSyncSuccess(outcome: LanSyncOutcome.Completed): String {
    val summary = outcome.mergedSummary
    val actionLabel = completionLabels.getValue(outcome.mode)
    val trustNote = if (outcome.pairedNewDevice) " · 已记住设备" else ""
    return "$actionLabel（${outcome.peerDeviceName}$trustNote）：${summary.favoritesCount} 收藏 · ${summary.totalHistoryCount} 历史 · ${summary.shelvesCount} 片单"
}

private val incomingMessages = mapOf<LanSyncMode, (String) -> String>(
    LanSyncMode.TWO_WAY to { name: String -> "已与 $name 完成双向合并" },
    LanSyncMode.PUSH to { name: String -> "已接收来自 $name 的推送并合并到本机" },
    LanSyncMode.PULL to { name: String -> "已向 $name 加密发送本机快照" },
    LanSyncMode.MEDIA_TRANSFER to { name: String -> "已向 $name 发送所选离线媒体" },
)

internal fun formatIncomingSync(event: LanSyncIncomingEvent): String {
    val message = incomingMessages.getValue(event.mode)(event.peerDeviceName)
    val summary = event.mergedSummary
    return if (event.mode == LanSyncMode.TWO_WAY && summary != null) {
        "$message（${summary.favoritesCount} 收藏 · ${summary.totalHistoryCount} 历史）"
    } else {
        message
    }
}
