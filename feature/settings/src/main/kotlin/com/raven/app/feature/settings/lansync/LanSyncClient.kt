package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.core.security.LanSyncTrustStore
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Initiates authenticated, end-to-end encrypted LAN sync sessions with another Raven device. */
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
    media: LanMediaCatalog? = null,
) {
    private val transfer = LanSyncClientTransfer(backupDataRepository, backupValidator, trustStore, appVersion, clock, media)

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
        LanSyncMode.TWO_WAY, host, port, expectedDeviceId, pin, rememberDevice,
    ) as LanSyncOutcome.Completed

    suspend fun pushSnapshot(
        host: String,
        port: Int,
        expectedDeviceId: String? = null,
        pin: String? = null,
        rememberDevice: Boolean = true,
    ): LanSyncOutcome.Completed = executeSync(
        LanSyncMode.PUSH, host, port, expectedDeviceId, pin, rememberDevice,
    ) as LanSyncOutcome.Completed

    /** Pulls and decrypts a remote snapshot for later use with [applyConfirmedPull]. */
    suspend fun pullPreview(
        host: String,
        port: Int,
        expectedDeviceId: String? = null,
        pin: String? = null,
        rememberDevice: Boolean = true,
    ): LanSyncOutcome.PullPreviewReady = executeSync(
        LanSyncMode.PULL, host, port, expectedDeviceId, pin, rememberDevice,
    ) as LanSyncOutcome.PullPreviewReady

    suspend fun applyConfirmedPull(preview: LanSyncOutcome.PullPreviewReady): LanSyncOutcome.Completed =
        withContext(dispatchers.io) { transfer.applyConfirmedPull(preview) }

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
        validateEndpoint(cleanHost, port)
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
                val peer = LanSyncRemotePeer(
                    deviceId = helloAck.serverDeviceId,
                    deviceName = LanSyncTrustStore.normalizeDeviceName(helloAck.serverDeviceName),
                    host = cleanHost,
                    port = port,
                    appVersion = helloAck.serverAppVersion,
                )
                val newTrustSecret = sessionKeys.trustedSharedSecret?.takeIf { rememberDevice }
                if (newTrustSecret != null) {
                    trustStore.saveTrustedPeer(peer.deviceId, peer.deviceName, newTrustSecret, peer.host, peer.port, clock())
                }
                val channel = LanSyncSnapshotChannel(input, output, sessionKeys.sessionKey, localIdentity.localDeviceId, peer.deviceId, random)
                transfer.execute(mode, channel, peer, newTrustSecret != null, exportedSnapshot, choose)
            } finally {
                sessionKeys.wipe()
            }
        }
    }

    private fun validateEndpoint(host: String, port: Int) {
        if (!LanSyncAddressValidator.isAllowedLanIpv4(host, allowLoopbackForTest)) {
            throw LanSyncException(
                errorCode = LanSyncErrorCode.INVALID_PROTOCOL,
                message = "仅允许连接局域网私有 IPv4 地址 (10.x / 172.16-31.x / 192.168.x)",
            )
        }
        if (port !in 1024..65535) {
            throw LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "无效的同步端口：$port")
        }
    }
}
