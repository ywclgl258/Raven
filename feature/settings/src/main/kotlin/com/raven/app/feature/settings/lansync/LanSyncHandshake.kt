package com.raven.app.feature.settings.lansync

import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.core.security.LanSyncPake
import com.raven.app.core.security.LanSyncSessionKeys
import com.raven.app.core.security.LanSyncTrustState
import com.raven.app.core.security.LanSyncTrustStore
import com.raven.app.core.security.TrustedLanPeer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.encodeToString
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom

internal class LanSyncHandshake(
    private val input: InputStream,
    private val output: OutputStream,
    private val deadline: LanSyncHandshakeDeadline,
    private val random: SecureRandom,
) {
    data class Inbound(val hello: HelloPayload, val serverDeviceId: String, val keys: LanSyncSessionKeys)
    data class Outbound(val ack: HelloAckPayload, val keys: LanSyncSessionKeys)

    suspend fun accept(
        trustStore: LanSyncTrustStore,
        defaultDeviceName: String,
        appVersion: String,
        pairingCodes: LanSyncPairingCodes,
        pairingOwner: Any,
        remoteIp: String,
        clock: () -> Long,
    ): Inbound {
        val rawHello = read(LanSyncFrameCodec.FRAME_HELLO)
        val hello = decode<HelloPayload>(rawHello)
        if (hello.protocolVersion != PROTOCOL_VERSION || !isValidLanDeviceId(hello.clientDeviceId)) {
            throw invalidHandshake()
        }
        val nonce = decodeBase64(hello.clientNonceBase64, LanSyncCrypto.NONCE_BYTES)
        val peerRound1 = decodeBase64(hello.clientExchangeBase64)
        val identity = trustStore.loadOrCreate(defaultDeviceName)
        if (hello.clientDeviceId == identity.localDeviceId) throw invalidHandshake()
        if (hello.expectedServerDeviceId != null && hello.expectedServerDeviceId != identity.localDeviceId) {
            throw unexpectedPeer()
        }
        deadline.check()
        val attempt = if (hello.authMode == LanAuthMode.PIN_JPAKE) pairingCodes.reserve(pairingOwner) else null
        try {
            val trusted = if (attempt == null) {
                identity.trustedPeers.firstOrNull { it.deviceId == hello.clientDeviceId } ?: throw LanSyncException(
                    LanSyncErrorCode.NOT_TRUSTED, "本机尚未信任对方设备，请先使用新的配对码配对",
                )
            } else null
            deadline.check()
            val exchange = Exchange(LanSyncPake.Role.SERVER, identity.localDeviceId, attempt?.code?.pin)
            val rawAck = send(
                LanSyncFrameCodec.FRAME_HELLO_ACK,
                HelloAckPayload(
                    protocolVersion = PROTOCOL_VERSION,
                    serverDeviceId = identity.localDeviceId,
                    serverDeviceName = identity.localDeviceName,
                    serverAppVersion = appVersion,
                    authMode = hello.authMode,
                    serverNonceBase64 = LanSyncCrypto.encodeBase64(exchange.nonce),
                    serverExchangeBase64 = LanSyncCrypto.encodeBase64(exchange.round1),
                ),
            )
            val keys = exchange.derive(hello.clientDeviceId, nonce, peerRound1, rawHello, rawAck, trusted)
            try {
                verifyTag(LanSyncFrameCodec.FRAME_AUTH_CONFIRM, keys.clientAuthTag, hello.authMode)
                currentCoroutineContext().ensureActive()
                deadline.check()
                if (attempt != null) {
                    pairingCodes.consume(attempt)
                    if (hello.rememberDevice) {
                        trustStore.saveTrustedPeer(
                            deviceId = hello.clientDeviceId,
                            deviceName = hello.clientDeviceName,
                            sharedSecretBytes = checkNotNull(keys.trustedSharedSecret),
                            host = remoteIp,
                            nowMs = clock(),
                        )
                    }
                }
                write(LanSyncFrameCodec.FRAME_AUTH_OK, keys.serverAuthTag)
                deadline.finish()
                return Inbound(hello, identity.localDeviceId, keys)
            } catch (failure: Throwable) {
                keys.wipe()
                throw failure
            }
        } finally {
            attempt?.let(pairingCodes::release)
        }
    }

    fun connect(
        identity: LanSyncTrustState,
        appVersion: String,
        mode: LanSyncMode,
        expectedDeviceId: String?,
        pin: String?,
        trusted: TrustedLanPeer?,
        rememberDevice: Boolean,
    ): Outbound {
        val authMode = if (trusted == null) LanAuthMode.PIN_JPAKE else LanAuthMode.TRUSTED_ECDH
        val exchange = Exchange(LanSyncPake.Role.CLIENT, identity.localDeviceId, pin)
        val rawHello = send(
            LanSyncFrameCodec.FRAME_HELLO,
            HelloPayload(
                protocolVersion = PROTOCOL_VERSION,
                clientDeviceId = identity.localDeviceId,
                clientDeviceName = identity.localDeviceName,
                clientAppVersion = appVersion,
                expectedServerDeviceId = expectedDeviceId,
                syncMode = mode,
                authMode = authMode,
                rememberDevice = rememberDevice,
                clientNonceBase64 = LanSyncCrypto.encodeBase64(exchange.nonce),
                clientExchangeBase64 = LanSyncCrypto.encodeBase64(exchange.round1),
            ),
        )
        val rawAck = read(LanSyncFrameCodec.FRAME_HELLO_ACK)
        val ack = decode<HelloAckPayload>(rawAck)
        if (ack.protocolVersion != PROTOCOL_VERSION || ack.authMode != authMode ||
            !isValidLanDeviceId(ack.serverDeviceId) || ack.serverDeviceId == identity.localDeviceId
        ) {
            throw invalidHandshake()
        }
        if (expectedDeviceId != null && ack.serverDeviceId != expectedDeviceId) {
            throw unexpectedPeer()
        }
        val nonce = decodeBase64(ack.serverNonceBase64, LanSyncCrypto.NONCE_BYTES)
        val peerRound1 = decodeBase64(ack.serverExchangeBase64)
        val keys = exchange.derive(ack.serverDeviceId, nonce, peerRound1, rawHello, rawAck, trusted)
        try {
            write(LanSyncFrameCodec.FRAME_AUTH_CONFIRM, keys.clientAuthTag)
            verifyTag(LanSyncFrameCodec.FRAME_AUTH_OK, keys.serverAuthTag, authMode)
            deadline.finish()
            return Outbound(ack, keys)
        } catch (failure: Throwable) {
            keys.wipe()
            throw failure
        }
    }

    private inner class Exchange(private val role: LanSyncPake.Role, deviceId: String, pin: String?) {
        val nonce = LanSyncCrypto.randomBytes(LanSyncCrypto.NONCE_BYTES, random)
        private val pake = pin?.let { LanSyncPake(role, deviceId, nonce, it, random) }
        private val ecdh = if (pake == null) LanSyncCrypto.generateEphemeralKeyPair(random) else null
        val round1: ByteArray = pake?.createRound1() ?: checkNotNull(ecdh).public.encoded

        fun derive(
            peerDeviceId: String,
            peerNonce: ByteArray,
            peerRound1: ByteArray,
            rawHello: ByteArray,
            rawAck: ByteArray,
            trusted: TrustedLanPeer?,
        ): LanSyncSessionKeys {
            deadline.check()
            return try {
                if (pake != null) {
                    val localRound2 = pake.acceptRound1(peerDeviceId, peerNonce, peerRound1)
                    val frame = LanSyncFrameCodec.FRAME_PAKE_ROUND2
                    if (role == LanSyncPake.Role.CLIENT) {
                        write(frame, localRound2)
                        val peerRound2 = read(frame)
                        pake.deriveSessionKeys(peerRound2, handshakeTranscriptHash(rawHello, rawAck, localRound2, peerRound2))
                    } else {
                        val peerRound2 = read(frame)
                        write(frame, localRound2)
                        pake.deriveSessionKeys(peerRound2, handshakeTranscriptHash(rawHello, rawAck, peerRound2, localRound2))
                    }
                } else {
                    deriveTrustedKeys(peerRound1, checkNotNull(trusted), handshakeTranscriptHash(rawHello, rawAck))
                }
            } catch (failure: GeneralSecurityException) {
                throw invalidHandshake(failure)
            } catch (failure: IllegalArgumentException) {
                throw invalidHandshake(failure)
            }
        }

        private fun deriveTrustedKeys(peerKey: ByteArray, trusted: TrustedLanPeer, hash: ByteArray): LanSyncSessionKeys {
            val shared = LanSyncCrypto.computeEcdhSharedSecret(checkNotNull(ecdh).private, peerKey)
            try {
                val secret = trusted.decodeSharedSecret()
                try {
                    return LanSyncCrypto.deriveTrustedSessionKeys(shared, secret, hash)
                } finally {
                    secret.fill(0)
                }
            } finally {
                shared.fill(0)
            }
        }
    }

    private fun verifyTag(frameType: Byte, tag: ByteArray, mode: LanAuthMode) {
        val received = read(frameType)
        if (received.size != tag.size || !LanSyncCrypto.constantTimeEquals(tag, received)) {
            val message = if (mode == LanAuthMode.PIN_JPAKE) "配对码不正确或已刷新" else "设备信任凭据不匹配，请重新配对"
            throw LanSyncException(LanSyncErrorCode.AUTH_FAILED, message)
        }
    }

    private fun read(type: Byte): ByteArray {
        deadline.check()
        val frame = readNonErrorFrame(input, LanSyncConstants.MAX_HANDSHAKE_FRAME_BYTES)
        deadline.check()
        if (frame.type != type) throw invalidHandshake()
        return frame.payload
    }

    private fun write(type: Byte, payload: ByteArray) {
        deadline.check()
        LanSyncFrameCodec.writeFrame(output, type, payload)
    }

    private inline fun <reified T> send(type: Byte, payload: T): ByteArray =
        LanSyncJson.codec.encodeToString(payload).toByteArray(Charsets.UTF_8).also { write(type, it) }

    private inline fun <reified T> decode(bytes: ByteArray): T = try {
        LanSyncJson.codec.decodeFromString<T>(bytes.toString(Charsets.UTF_8))
    } catch (failure: IllegalArgumentException) {
        throw invalidHandshake(failure)
    }
}

private fun decodeBase64(encoded: String, size: Int? = null): ByteArray = try {
    LanSyncCrypto.decodeBase64(encoded).also { require(size == null || it.size == size) }
} catch (failure: IllegalArgumentException) {
    throw invalidHandshake(failure)
}

private fun invalidHandshake(cause: Throwable? = null) =
    LanSyncException(LanSyncErrorCode.INVALID_PROTOCOL, "局域网同步握手无效或协议版本不兼容", cause)

private fun unexpectedPeer() =
    LanSyncException(LanSyncErrorCode.AUTH_FAILED, "对端设备身份与预期不一致，已拒绝连接")

internal fun isValidLanDeviceId(id: String): Boolean = id.length in 1..64 && id.all {
    it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_'
}
