package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.model.BackupSummary as DatabaseBackupSummary
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.security.BackupSummary as SecurityBackupSummary
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.core.security.LanSyncSessionKeys
import com.raven.app.core.security.LanSyncTrustStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom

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

/**
 * Embedded LAN TCP sync server accepting RFC1918 peer connections (and loopback in unit tests).
 */
class LanSyncServer(
    private val backupDataRepository: BackupDataRepository,
    private val backupValidator: BackupValidator,
    private val trustStore: LanSyncTrustStore,
    private val appVersion: String,
    private val dispatchers: AppDispatchers,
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
            executeServerTransfer(
                syncMode = hello.syncMode,
                clientDeviceId = hello.clientDeviceId,
                serverDeviceId = serverDeviceId,
                peerName = LanSyncTrustStore.normalizeDeviceName(hello.clientDeviceName),
                remoteIp = remoteIp,
                sessionKey = keys.sessionKey,
                input = input,
                output = output,
                onIncomingEvent = onIncomingEvent,
            )
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: LanSyncException) {
            if (!socket.isClosed) {
                sendError(output, failure.errorCode ?: LanSyncErrorCode.INTERNAL_ERROR, failure.message ?: "同步失败")
            }
        } catch (failure: java.io.IOException) {
            throw failure
        } catch (_: Exception) {
            if (!socket.isClosed) sendError(output, LanSyncErrorCode.INTERNAL_ERROR, "局域网同步服务异常")
        } finally {
            sessionKeys?.wipe()
        }
    }

    private suspend fun executeServerTransfer(
        syncMode: LanSyncMode,
        clientDeviceId: String,
        serverDeviceId: String,
        peerName: String,
        remoteIp: String,
        sessionKey: ByteArray,
        input: BufferedInputStream,
        output: BufferedOutputStream,
        onIncomingEvent: (LanSyncIncomingEvent) -> Unit,
    ) {
        when (syncMode) {
            LanSyncMode.MEDIA_TRANSFER -> {
                val channel = LanMediaChannel(input, output, sessionKey, clientDeviceId, serverDeviceId)
                if (sendMedia(channel, checkNotNull(media)) > 0) {
                    val now = clock()
                    trustStore.recordSyncSuccess(clientDeviceId, peerName, remoteIp, 0, now)
                    onIncomingEvent(LanSyncIncomingEvent(clientDeviceId, peerName, syncMode, now, null))
                }
            }
            LanSyncMode.TWO_WAY -> {
                val frame = LanSyncFrameCodec.readFrame(input, LanSyncConstants.MAX_ENCRYPTED_FRAME_BYTES)
                if (frame.type != LanSyncFrameCodec.FRAME_DATA_SNAPSHOT) {
                    sendError(output, LanSyncErrorCode.INVALID_PROTOCOL, "双向同步阶段期望收到数据快照")
                    return
                }
                val compressed = LanSyncEnvelopeCipher.decryptEnvelope(
                    sessionKey = sessionKey,
                    frameType = LanSyncFrameCodec.FRAME_DATA_SNAPSHOT,
                    sequence = 1,
                    clientDeviceId = clientDeviceId,
                    serverDeviceId = serverDeviceId,
                    rawEnvelopeBytes = frame.payload,
                )
                val (incomingPayload, _) = LanSyncEnvelopeCipher.decodeCompressedBackup(compressed, backupValidator)
                val mergedSummary = backupDataRepository.applyBackup(incomingPayload, appVersion = appVersion)
                val mergedPayload = backupDataRepository.exportPayload(appVersion = appVersion)
                val mergedCompressed = LanSyncEnvelopeCipher.encodeCompressedBackup(mergedPayload)
                val responseEnvelope = LanSyncEnvelopeCipher.encryptJsonPayload(
                    sessionKey = sessionKey,
                    frameType = LanSyncFrameCodec.FRAME_DATA_SNAPSHOT,
                    sequence = 2,
                    clientDeviceId = clientDeviceId,
                    serverDeviceId = serverDeviceId,
                    plaintext = mergedCompressed,
                    random = random,
                )
                LanSyncFrameCodec.writeFrame(output, LanSyncFrameCodec.FRAME_DATA_SNAPSHOT, responseEnvelope)
                val now = clock()
                trustStore.recordSyncSuccess(clientDeviceId, peerName, host = remoteIp, port = 0, nowMs = now)
                onIncomingEvent(
                    LanSyncIncomingEvent(
                        peerDeviceId = clientDeviceId,
                        peerDeviceName = peerName,
                        mode = syncMode,
                        completedAtMs = now,
                        mergedSummary = mergedSummary,
                    ),
                )
            }

            LanSyncMode.PUSH -> {
                val frame = LanSyncFrameCodec.readFrame(input, LanSyncConstants.MAX_ENCRYPTED_FRAME_BYTES)
                if (frame.type != LanSyncFrameCodec.FRAME_DATA_SNAPSHOT) {
                    sendError(output, LanSyncErrorCode.INVALID_PROTOCOL, "接收推送阶段期望收到数据快照")
                    return
                }
                val compressed = LanSyncEnvelopeCipher.decryptEnvelope(
                    sessionKey = sessionKey,
                    frameType = LanSyncFrameCodec.FRAME_DATA_SNAPSHOT,
                    sequence = 1,
                    clientDeviceId = clientDeviceId,
                    serverDeviceId = serverDeviceId,
                    rawEnvelopeBytes = frame.payload,
                )
                val (incomingPayload, _) = LanSyncEnvelopeCipher.decodeCompressedBackup(compressed, backupValidator)
                val mergedSummary = backupDataRepository.applyBackup(incomingPayload, appVersion = appVersion)
                val ackJson = LanSyncJson.codec.encodeToString(
                    SyncAckPayload(mergedSummary = BackupSummarySnapshot.from(mergedSummary)),
                ).toByteArray(Charsets.UTF_8)
                val responseEnvelope = LanSyncEnvelopeCipher.encryptJsonPayload(
                    sessionKey = sessionKey,
                    frameType = LanSyncFrameCodec.FRAME_SYNC_ACK,
                    sequence = 2,
                    clientDeviceId = clientDeviceId,
                    serverDeviceId = serverDeviceId,
                    plaintext = ackJson,
                    random = random,
                )
                LanSyncFrameCodec.writeFrame(output, LanSyncFrameCodec.FRAME_SYNC_ACK, responseEnvelope)
                val now = clock()
                trustStore.recordSyncSuccess(clientDeviceId, peerName, host = remoteIp, port = 0, nowMs = now)
                onIncomingEvent(
                    LanSyncIncomingEvent(
                        peerDeviceId = clientDeviceId,
                        peerDeviceName = peerName,
                        mode = syncMode,
                        completedAtMs = now,
                        mergedSummary = mergedSummary,
                    ),
                )
            }

            LanSyncMode.PULL -> {
                val localPayload = backupDataRepository.exportPayload(appVersion = appVersion)
                val compressed = LanSyncEnvelopeCipher.encodeCompressedBackup(localPayload)
                val responseEnvelope = LanSyncEnvelopeCipher.encryptJsonPayload(
                    sessionKey = sessionKey,
                    frameType = LanSyncFrameCodec.FRAME_DATA_SNAPSHOT,
                    sequence = 1,
                    clientDeviceId = clientDeviceId,
                    serverDeviceId = serverDeviceId,
                    plaintext = compressed,
                    random = random,
                )
                LanSyncFrameCodec.writeFrame(output, LanSyncFrameCodec.FRAME_DATA_SNAPSHOT, responseEnvelope)
                val now = clock()
                trustStore.recordSyncSuccess(clientDeviceId, peerName, host = remoteIp, port = 0, nowMs = now)
                onIncomingEvent(
                    LanSyncIncomingEvent(
                        peerDeviceId = clientDeviceId,
                        peerDeviceName = peerName,
                        mode = syncMode,
                        completedAtMs = now,
                        mergedSummary = null,
                    ),
                )
            }
        }
    }

    private fun sendError(output: BufferedOutputStream, code: LanSyncErrorCode, message: String) {
        val bytes = LanSyncJson.codec.encodeToString(ErrorPayload(code = code, message = message))
            .toByteArray(Charsets.UTF_8)
        LanSyncFrameCodec.writeFrame(output, LanSyncFrameCodec.FRAME_ERROR, bytes)
    }
}

/**
 * Initiates authenticated, end-to-end encrypted LAN sync sessions with another Raven device.
 */
class LanSyncClient(
    private val backupDataRepository: BackupDataRepository,
    private val backupValidator: BackupValidator,
    private val trustStore: LanSyncTrustStore,
    private val appVersion: String,
    private val dispatchers: AppDispatchers,
    private val defaultDeviceName: String = LanSyncTrustStore.DEFAULT_DEVICE_NAME,
    private val allowLoopbackForTest: Boolean = false,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val media: LanMediaCatalog? = null,
) {

    suspend fun receiveMedia(
        host: String, port: Int, expectedDeviceId: String?, pin: String?, rememberDevice: Boolean,
        choose: suspend (List<LanMediaOffer>) -> Set<String>,
    ): LanSyncOutcome.MediaReceived = executeSync(
        LanSyncMode.MEDIA_TRANSFER, host, port, expectedDeviceId, pin, rememberDevice, choose,
    ) as LanSyncOutcome.MediaReceived

    suspend fun syncTwoWay(
        host: String,
        port: Int,
        expectedDeviceId: String? = null,
        pin: String? = null,
        rememberDevice: Boolean = true,
    ): LanSyncOutcome.Completed = executeSync(
        mode = LanSyncMode.TWO_WAY,
        host = host,
        port = port,
        expectedDeviceId = expectedDeviceId,
        pin = pin,
        rememberDevice = rememberDevice,
    ) as LanSyncOutcome.Completed

    suspend fun pushSnapshot(
        host: String,
        port: Int,
        expectedDeviceId: String? = null,
        pin: String? = null,
        rememberDevice: Boolean = true,
    ): LanSyncOutcome.Completed = executeSync(
        mode = LanSyncMode.PUSH,
        host = host,
        port = port,
        expectedDeviceId = expectedDeviceId,
        pin = pin,
        rememberDevice = rememberDevice,
    ) as LanSyncOutcome.Completed

    /**
     * Pulls and decrypts the remote snapshot without mutating the local database until
     * [applyConfirmedPull] is called.
     */
    suspend fun pullPreview(
        host: String,
        port: Int,
        expectedDeviceId: String? = null,
        pin: String? = null,
        rememberDevice: Boolean = true,
    ): LanSyncOutcome.PullPreviewReady = executeSync(
        mode = LanSyncMode.PULL,
        host = host,
        port = port,
        expectedDeviceId = expectedDeviceId,
        pin = pin,
        rememberDevice = rememberDevice,
    ) as LanSyncOutcome.PullPreviewReady

    suspend fun applyConfirmedPull(preview: LanSyncOutcome.PullPreviewReady): LanSyncOutcome.Completed =
        withContext(dispatchers.io) {
            val summary = backupDataRepository.applyBackup(preview.payload, appVersion = appVersion)
            val now = clock()
            trustStore.recordSyncSuccess(
                deviceId = preview.peerDeviceId,
                deviceName = preview.peerDeviceName,
                host = preview.peerHost,
                port = preview.peerPort,
                nowMs = now,
            )
            LanSyncOutcome.Completed(
                peerDeviceId = preview.peerDeviceId,
                peerDeviceName = preview.peerDeviceName,
                mode = LanSyncMode.PULL,
                mergedSummary = summary,
                pairedNewDevice = preview.pairedNewDevice,
                syncedAtMs = now,
            )
        }

    private suspend fun executeSync(
        mode: LanSyncMode,
        host: String,
        port: Int,
        expectedDeviceId: String?,
        pin: String?,
        rememberDevice: Boolean,
        choose: (suspend (List<LanMediaOffer>) -> Set<String>)? = null,
    ): LanSyncOutcome = withContext(dispatchers.io) {
        val cleanHost = host.trim()
        if (!LanSyncAddressValidator.isAllowedLanIpv4(cleanHost, allowLoopbackForTest)) {
            throw LanSyncException(
                errorCode = LanSyncErrorCode.INVALID_PROTOCOL,
                message = "仅允许连接局域网私有 IPv4 地址 (10.x / 172.16-31.x / 192.168.x)",
            )
        }
        if (port !in 1024..65535) {
            throw LanSyncException(
                errorCode = LanSyncErrorCode.INVALID_PROTOCOL,
                message = "无效的同步端口：$port",
            )
        }

        val normalizedPin = pin?.trim()?.ifEmpty { null }
        val expectedId = expectedDeviceId?.takeUnless(String::isBlank)
        val trustedPeer = if (normalizedPin == null) expectedId?.let(trustStore::findTrustedPeer) else null
        if (trustedPeer == null && (normalizedPin == null || !LanSyncCrypto.isPairingPin(normalizedPin))) {
            throw LanSyncException(
                errorCode = LanSyncErrorCode.AUTH_FAILED,
                message = "请输入对端设备显示的 6 位数字配对码",
            )
        }

        val localIdentity = trustStore.loadOrCreate(defaultDeviceName)
        if (expectedId == localIdentity.localDeviceId) {
            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "不能与当前本机设备发起同步")
        }

        val exportedSnapshot = if (mode == LanSyncMode.TWO_WAY || mode == LanSyncMode.PUSH) {
            val payload = backupDataRepository.exportPayload(appVersion = appVersion)
            backupValidator.validate(payload)
            payload
        } else {
            null
        }

        val socket = Socket()
        socket.useLanConnection { deadline ->
            socket.connect(InetSocketAddress(cleanHost, port), LanSyncConstants.SOCKET_CONNECT_TIMEOUT_MS)
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val (helloAck, sessionKeys) = LanSyncHandshake(input, output, deadline, random).connect(
                localIdentity, appVersion, mode, expectedId, normalizedPin, trustedPeer, rememberDevice,
            )
            try {
                currentCoroutineContext().ensureActive()
                socket.soTimeout = if (mode == LanSyncMode.MEDIA_TRANSFER) MEDIA_TIMEOUT_MS
                    else LanSyncConstants.SOCKET_READ_TIMEOUT_MS
                val peerName = LanSyncTrustStore.normalizeDeviceName(helloAck.serverDeviceName)
                val newTrustSecret = sessionKeys.trustedSharedSecret?.takeIf { rememberDevice }
                val pairedNewDevice = newTrustSecret != null
                if (newTrustSecret != null) {
                    trustStore.saveTrustedPeer(
                        deviceId = helloAck.serverDeviceId,
                        deviceName = peerName,
                        sharedSecretBytes = newTrustSecret,
                        host = cleanHost,
                        port = port,
                        nowMs = clock(),
                    )
                }

                when (mode) {
                    LanSyncMode.MEDIA_TRANSFER -> {
                        val channel = LanMediaChannel(input, output, sessionKeys.sessionKey, localIdentity.localDeviceId, helloAck.serverDeviceId)
                        val count = receiveSelectedMedia(channel, checkNotNull(media), helloAck.serverDeviceId, checkNotNull(choose))
                        if (count > 0) trustStore.recordSyncSuccess(helloAck.serverDeviceId, peerName, cleanHost, port, clock())
                        LanSyncOutcome.MediaReceived(count)
                    }
                    LanSyncMode.TWO_WAY -> {
                        val compressed = LanSyncEnvelopeCipher.encodeCompressedBackup(exportedSnapshot!!)
                        val outEnvelope = LanSyncEnvelopeCipher.encryptJsonPayload(
                            sessionKey = sessionKeys.sessionKey,
                            frameType = LanSyncFrameCodec.FRAME_DATA_SNAPSHOT,
                            sequence = 1,
                            clientDeviceId = localIdentity.localDeviceId,
                            serverDeviceId = helloAck.serverDeviceId,
                            plaintext = compressed,
                            random = random,
                        )
                        LanSyncFrameCodec.writeFrame(output, LanSyncFrameCodec.FRAME_DATA_SNAPSHOT, outEnvelope)

                        val inFrame = readNonErrorFrame(input, LanSyncConstants.MAX_ENCRYPTED_FRAME_BYTES)
                        if (inFrame.type != LanSyncFrameCodec.FRAME_DATA_SNAPSHOT) {
                            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "期望收到合并后的加密快照")
                        }
                        val inCompressed = LanSyncEnvelopeCipher.decryptEnvelope(
                            sessionKey = sessionKeys.sessionKey,
                            frameType = LanSyncFrameCodec.FRAME_DATA_SNAPSHOT,
                            sequence = 2,
                            clientDeviceId = localIdentity.localDeviceId,
                            serverDeviceId = helloAck.serverDeviceId,
                            rawEnvelopeBytes = inFrame.payload,
                        )
                        val (mergedRemotePayload, _) = LanSyncEnvelopeCipher.decodeCompressedBackup(
                            inCompressed,
                            backupValidator,
                        )
                        val mergedSummary = backupDataRepository.applyBackup(
                            mergedRemotePayload,
                            appVersion = appVersion,
                        )
                        val now = clock()
                        trustStore.recordSyncSuccess(
                            deviceId = helloAck.serverDeviceId,
                            deviceName = peerName,
                            host = cleanHost,
                            port = port,
                            nowMs = now,
                        )
                        LanSyncOutcome.Completed(
                            peerDeviceId = helloAck.serverDeviceId,
                            peerDeviceName = peerName,
                            mode = LanSyncMode.TWO_WAY,
                            mergedSummary = mergedSummary,
                            pairedNewDevice = pairedNewDevice,
                            syncedAtMs = now,
                        )
                    }

                    LanSyncMode.PUSH -> {
                        val compressed = LanSyncEnvelopeCipher.encodeCompressedBackup(exportedSnapshot!!)
                        val outEnvelope = LanSyncEnvelopeCipher.encryptJsonPayload(
                            sessionKey = sessionKeys.sessionKey,
                            frameType = LanSyncFrameCodec.FRAME_DATA_SNAPSHOT,
                            sequence = 1,
                            clientDeviceId = localIdentity.localDeviceId,
                            serverDeviceId = helloAck.serverDeviceId,
                            plaintext = compressed,
                            random = random,
                        )
                        LanSyncFrameCodec.writeFrame(output, LanSyncFrameCodec.FRAME_DATA_SNAPSHOT, outEnvelope)

                        val ackResponse = readNonErrorFrame(input, LanSyncConstants.MAX_HANDSHAKE_FRAME_BYTES)
                        if (ackResponse.type != LanSyncFrameCodec.FRAME_SYNC_ACK) {
                            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "对端未返回推送确认")
                        }
                        val ackPlain = LanSyncEnvelopeCipher.decryptEnvelope(
                            sessionKey = sessionKeys.sessionKey,
                            frameType = LanSyncFrameCodec.FRAME_SYNC_ACK,
                            sequence = 2,
                            clientDeviceId = localIdentity.localDeviceId,
                            serverDeviceId = helloAck.serverDeviceId,
                            rawEnvelopeBytes = ackResponse.payload,
                        )
                        val ack = LanSyncJson.codec.decodeFromString<SyncAckPayload>(String(ackPlain, Charsets.UTF_8))
                        val now = clock()
                        trustStore.recordSyncSuccess(
                            deviceId = helloAck.serverDeviceId,
                            deviceName = peerName,
                            host = cleanHost,
                            port = port,
                            nowMs = now,
                        )
                        LanSyncOutcome.Completed(
                            peerDeviceId = helloAck.serverDeviceId,
                            peerDeviceName = peerName,
                            mode = LanSyncMode.PUSH,
                            mergedSummary = ack.mergedSummary.toDatabaseSummary(now, appVersion),
                            pairedNewDevice = pairedNewDevice,
                            syncedAtMs = now,
                        )
                    }

                    LanSyncMode.PULL -> {
                        val inFrame = readNonErrorFrame(input, LanSyncConstants.MAX_ENCRYPTED_FRAME_BYTES)
                        if (inFrame.type != LanSyncFrameCodec.FRAME_DATA_SNAPSHOT) {
                            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "拉取模式期望收到加密快照")
                        }
                        val inCompressed = LanSyncEnvelopeCipher.decryptEnvelope(
                            sessionKey = sessionKeys.sessionKey,
                            frameType = LanSyncFrameCodec.FRAME_DATA_SNAPSHOT,
                            sequence = 1,
                            clientDeviceId = localIdentity.localDeviceId,
                            serverDeviceId = helloAck.serverDeviceId,
                            rawEnvelopeBytes = inFrame.payload,
                        )
                        val (remotePayload, summary) = LanSyncEnvelopeCipher.decodeCompressedBackup(
                            inCompressed,
                            backupValidator,
                        )
                        val warnings = buildPullWarnings(summary)
                        LanSyncOutcome.PullPreviewReady(
                            peerDeviceId = helloAck.serverDeviceId,
                            peerDeviceName = peerName,
                            peerHost = cleanHost,
                            peerPort = port,
                            peerAppVersion = helloAck.serverAppVersion,
                            payload = remotePayload,
                            summary = summary,
                            warnings = warnings,
                            diffStats = previewDiff(backupDataRepository.exportPayload(appVersion), remotePayload),
                            pairedNewDevice = pairedNewDevice,
                            fetchedAtMs = clock(),
                        )
                    }
                }
            } finally {
                sessionKeys.wipe()
            }
        }
    }

    private fun buildPullWarnings(summary: SecurityBackupSummary): List<String> = buildList {
        if (summary.retiredSiteIdsPresent.isNotEmpty()) {
            add("包含已退役站点历史（${summary.retiredSiteIdsPresent.joinToString(", ") { it.value }}），合并后会继续保留用于查阅。")
        }
    }
}
