package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.model.BackupSummary as DatabaseBackupSummary
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.security.BackupSummary as SecurityBackupSummary
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.LanSyncSessionKeys
import com.raven.app.core.security.LanSyncTrustStore
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.Socket
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class LanSyncIncomingEvent(
    val peerDeviceId: String,
    val peerDeviceName: String,
    val mode: LanSyncMode,
    val completedAtMs: Long,
    val mergedSummary: DatabaseBackupSummary?,
)

sealed interface LanSyncOutcome {
    data class MediaReceived(val count: Int) : LanSyncOutcome

    data class Completed(
        val peerDeviceId: String,
        val peerDeviceName: String,
        val mode: LanSyncMode,
        val mergedSummary: DatabaseBackupSummary,
        val pairedNewDevice: Boolean,
        val syncedAtMs: Long,
    ) : LanSyncOutcome

    data class PullPreviewReady(
        val peerDeviceId: String,
        val peerDeviceName: String,
        val peerHost: String,
        val peerPort: Int,
        val peerAppVersion: String,
        val payload: RavenBackupPayload,
        val summary: SecurityBackupSummary,
        val warnings: List<String>,
        val pairedNewDevice: Boolean,
        val fetchedAtMs: Long,
        val diffStats: LanSyncDiffStats,
    ) : LanSyncOutcome
}

/** Embedded LAN TCP sync server accepting RFC1918 peer connections. */
class LanSyncServer(
    private val backupDataRepository: BackupDataRepository,
    private val backupValidator: BackupValidator,
    private val trustStore: LanSyncTrustStore,
    private val appVersion: String,
    dispatchers: AppDispatchers,
    private val defaultDeviceName: String = LanSyncTrustStore.DEFAULT_DEVICE_NAME,
    private val allowLoopbackForTest: Boolean = false,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val media: LanMediaCatalog? = null,
) {
    private val listener = LanSyncListener(dispatchers.io)
    private val pairingCodes = LanSyncPairingCodes(random)

    fun isRunning(): Boolean = listener.isRunning()

    fun listeningPort(): Int = listener.listeningPort()

    fun currentPin(): String = pairingCodes.currentPin()

    fun rotatePin() = pairingCodes.rotate()

    internal suspend fun observePairingPin(onPin: (String) -> Unit) = pairingCodes.observePin(onPin)

    suspend fun start(
        scope: CoroutineScope,
        onIncomingEvent: (LanSyncIncomingEvent) -> Unit = {},
    ): Int {
        val pairingOwner = Any()
        return listener.start(
            scope = scope,
            onBound = { pairingCodes.open(pairingOwner) },
            onClosed = { pairingCodes.close(pairingOwner) },
        ) { socket, deadline ->
            handleConnection(socket, deadline, pairingOwner, onIncomingEvent)
        }
    }

    fun stop() = listener.stop()

    private suspend fun handleConnection(
        socket: Socket,
        deadline: LanSyncHandshakeDeadline,
        pairingOwner: Any,
        onIncomingEvent: (LanSyncIncomingEvent) -> Unit,
    ) {
        val remoteIp = socket.inetAddress.hostAddress.orEmpty()
        if (!LanSyncAddressValidator.isAllowedLanIpv4(remoteIp, allowLoopbackForTest)) return

        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        var sessionKeys: LanSyncSessionKeys? = null
        try {
            val (hello, serverDeviceId, keys) = LanSyncHandshake(input, output, deadline, random).accept(
                trustStore, defaultDeviceName, appVersion, pairingCodes, pairingOwner, remoteIp, clock,
            )
            sessionKeys = keys
            currentCoroutineContext().ensureActive()
            socket.soTimeout = if (hello.syncMode == LanSyncMode.MEDIA_TRANSFER) MEDIA_TIMEOUT_MS
                else LanSyncConstants.SOCKET_READ_TIMEOUT_MS
            val channel = LanSyncSnapshotChannel(input, output, keys.sessionKey, hello.clientDeviceId, serverDeviceId, random)
            executeServerTransfer(hello, remoteIp, channel, output, onIncomingEvent)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: LanSyncException) {
            if (!socket.isClosed) {
                sendError(output, failure.errorCode ?: LanSyncErrorCode.INTERNAL_ERROR, failure.message ?: "同步失败")
            }
        } catch (failure: IOException) {
            throw failure
        } catch (_: Exception) {
            if (!socket.isClosed) sendError(output, LanSyncErrorCode.INTERNAL_ERROR, "局域网同步服务异常")
        } finally {
            sessionKeys?.wipe()
        }
    }

    private suspend fun executeServerTransfer(
        hello: HelloPayload,
        remoteIp: String,
        channel: LanSyncSnapshotChannel,
        output: BufferedOutputStream,
        onIncomingEvent: (LanSyncIncomingEvent) -> Unit,
    ) {
        val mode = hello.syncMode
        val peerName = LanSyncTrustStore.normalizeDeviceName(hello.clientDeviceName)
        val mergedSummary = when (mode) {
            LanSyncMode.MEDIA_TRANSFER -> {
                if (sendMedia(channel.openMediaChannel(), checkNotNull(media)) == 0) return
                null
            }
            LanSyncMode.TWO_WAY, LanSyncMode.PUSH -> applyClientSnapshot(mode, channel, output) ?: return
            LanSyncMode.PULL -> {
                val localPayload = backupDataRepository.exportPayload(appVersion = appVersion)
                channel.sendSnapshot(sequence = 1, payload = localPayload)
                null
            }
        }
        val now = clock()
        trustStore.recordSyncSuccess(hello.clientDeviceId, peerName, host = remoteIp, port = 0, nowMs = now)
        onIncomingEvent(LanSyncIncomingEvent(hello.clientDeviceId, peerName, mode, now, mergedSummary))
    }

    private suspend fun applyClientSnapshot(
        mode: LanSyncMode,
        channel: LanSyncSnapshotChannel,
        output: BufferedOutputStream,
    ): DatabaseBackupSummary? {
        val payload = channel.receiveClientSnapshot(backupValidator)
        if (payload == null) {
            val message = if (mode == LanSyncMode.TWO_WAY) "双向同步阶段期望收到数据快照"
                else "接收推送阶段期望收到数据快照"
            sendError(output, LanSyncErrorCode.INVALID_PROTOCOL, message)
            return null
        }
        val mergedSummary = backupDataRepository.applyBackup(payload, appVersion = appVersion)
        if (mode == LanSyncMode.TWO_WAY) {
            val mergedPayload = backupDataRepository.exportPayload(appVersion = appVersion)
            channel.sendSnapshot(sequence = 2, payload = mergedPayload)
        } else {
            channel.sendPushAck(mergedSummary)
        }
        return mergedSummary
    }

    private fun sendError(output: BufferedOutputStream, code: LanSyncErrorCode, message: String) {
        val bytes = LanSyncJson.codec.encodeToString(ErrorPayload(code = code, message = message))
            .toByteArray(Charsets.UTF_8)
        LanSyncFrameCodec.writeFrame(output, LanSyncFrameCodec.FRAME_ERROR, bytes)
    }
}
