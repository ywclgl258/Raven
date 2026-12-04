package com.raven.app.feature.settings.lansync

import com.raven.app.core.database.model.BackupSummary as DatabaseBackupSummary
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.security.BackupSummary as SecurityBackupSummary
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.LanSyncTrustStore

internal data class LanSyncRemotePeer(
    val deviceId: String,
    val deviceName: String,
    val host: String,
    val port: Int,
    val appVersion: String,
)

internal class LanSyncClientTransfer(
    private val backupDataRepository: BackupDataRepository,
    private val backupValidator: BackupValidator,
    private val trustStore: LanSyncTrustStore,
    private val appVersion: String,
    private val clock: () -> Long,
    private val media: LanMediaDestination?,
) {
    suspend fun execute(
        mode: LanSyncMode,
        channel: LanSyncSnapshotChannel,
        peer: LanSyncRemotePeer,
        pairedNewDevice: Boolean,
        exportedSnapshot: RavenBackupPayload?,
        choose: (suspend (List<LanMediaOffer>) -> Set<String>)?,
    ): LanSyncOutcome = when (mode) {
        LanSyncMode.MEDIA_TRANSFER -> {
            val count = receiveSelectedMedia(channel.openMediaChannel(), checkNotNull(media), peer.deviceId, checkNotNull(choose))
            if (count > 0) recordSyncSuccess(peer, clock())
            LanSyncOutcome.MediaReceived(count)
        }
        LanSyncMode.TWO_WAY, LanSyncMode.PUSH ->
            sendSnapshot(mode, channel, peer, pairedNewDevice, checkNotNull(exportedSnapshot))
        LanSyncMode.PULL -> receivePullPreview(channel, peer, pairedNewDevice)
    }

    suspend fun applyConfirmedPull(preview: LanSyncOutcome.PullPreviewReady): LanSyncOutcome.Completed {
        val summary = backupDataRepository.applyBackup(preview.payload, appVersion = appVersion)
        val peer = LanSyncRemotePeer(
            preview.peerDeviceId, preview.peerDeviceName, preview.peerHost, preview.peerPort, preview.peerAppVersion,
        )
        return complete(peer, LanSyncMode.PULL, preview.pairedNewDevice) { summary }
    }

    private suspend fun sendSnapshot(
        mode: LanSyncMode,
        channel: LanSyncSnapshotChannel,
        peer: LanSyncRemotePeer,
        pairedNewDevice: Boolean,
        snapshot: RavenBackupPayload,
    ): LanSyncOutcome.Completed {
        channel.sendSnapshot(sequence = 1, payload = snapshot)
        if (mode == LanSyncMode.PUSH) {
            val ack = channel.receivePushAck()
            return complete(peer, mode, pairedNewDevice) { now -> ack.mergedSummary.toDatabaseSummary(now, appVersion) }
        }
        val (payload, _) = channel.receiveServerSnapshot(
            sequence = 2,
            validator = backupValidator,
            expectedSnapshotMessage = "期望收到合并后的加密快照",
        )
        val summary = backupDataRepository.applyBackup(payload, appVersion = appVersion)
        return complete(peer, mode, pairedNewDevice) { summary }
    }

    private suspend fun receivePullPreview(
        channel: LanSyncSnapshotChannel,
        peer: LanSyncRemotePeer,
        pairedNewDevice: Boolean,
    ): LanSyncOutcome.PullPreviewReady {
        val (remotePayload, summary) = channel.receiveServerSnapshot(
            sequence = 1,
            validator = backupValidator,
            expectedSnapshotMessage = "拉取模式期望收到加密快照",
        )
        val warnings = buildPullWarnings(summary)
        return LanSyncOutcome.PullPreviewReady(
            peerDeviceId = peer.deviceId,
            peerDeviceName = peer.deviceName,
            peerHost = peer.host,
            peerPort = peer.port,
            peerAppVersion = peer.appVersion,
            payload = remotePayload,
            summary = summary,
            warnings = warnings,
            diffStats = previewDiff(backupDataRepository.exportPayload(appVersion), remotePayload),
            pairedNewDevice = pairedNewDevice,
            fetchedAtMs = clock(),
        )
    }

    private fun complete(
        peer: LanSyncRemotePeer,
        mode: LanSyncMode,
        pairedNewDevice: Boolean,
        mergedSummary: (Long) -> DatabaseBackupSummary,
    ): LanSyncOutcome.Completed {
        val now = clock()
        recordSyncSuccess(peer, now)
        return LanSyncOutcome.Completed(peer.deviceId, peer.deviceName, mode, mergedSummary(now), pairedNewDevice, now)
    }

    private fun recordSyncSuccess(peer: LanSyncRemotePeer, now: Long) {
        trustStore.recordSyncSuccess(peer.deviceId, peer.deviceName, peer.host, peer.port, now)
    }

    private fun buildPullWarnings(summary: SecurityBackupSummary): List<String> = buildList {
        if (summary.retiredSiteIdsPresent.isNotEmpty()) {
            add("包含已退役站点历史（${summary.retiredSiteIdsPresent.joinToString(", ") { it.value }}），合并后会继续保留用于查阅。")
        }
    }
}
