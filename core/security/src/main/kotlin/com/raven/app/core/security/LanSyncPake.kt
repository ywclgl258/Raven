package com.raven.app.core.security

import com.raven.app.core.common.RustParsers
import java.io.Closeable
import java.security.SecureRandom

/** One Rust-backed NIST-3072 J-PAKE exchange (ops 772..=775). Zero BouncyCastle dependency in production. */
class LanSyncPake(
    private val role: Role,
    deviceId: String,
    nonce: ByteArray,
    pin: String,
    @Suppress("UNUSED_PARAMETER") random: SecureRandom,
) : Closeable {
    enum class Role { CLIENT, SERVER }

    private val myId: String
    private var handle: Int = 0
    private var cachedRound1: ByteArray? = null

    init {
        require(LanSyncCrypto.isPairingPin(pin))
        RustParsers.loadOrThrow()
        myId = participantId(role, deviceId, nonce)
        val started = RustParsers.cryptoRequest(772, {
            text(myId)
            text(pin)
        }) {
            val ok = int()
            if (ok == 1) {
                val id = int()
                val round1 = bytes()
                require(round1.size == ROUND1_BYTES)
                id to round1
            } else {
                null
            }
        }
        if (started == null) throw IllegalArgumentException("无法初始化 J-PAKE 会话")
        handle = started.first
        cachedRound1 = started.second
    }

    fun createRound1(): ByteArray {
        val round1 = cachedRound1
        check(round1 != null) { "J-PAKE 会话已关闭" }
        return round1.copyOf()
    }

    fun acceptRound1(peerDeviceId: String, peerNonce: ByteArray, peerRound1: ByteArray): ByteArray {
        require(peerRound1.size == ROUND1_BYTES) { "J-PAKE 载荷长度无效" }
        val activeHandle = handle
        check(activeHandle > 0) { "J-PAKE 会话已关闭" }
        val peerRole = if (role == Role.CLIENT) Role.SERVER else Role.CLIENT
        val peerId = participantId(peerRole, peerDeviceId, peerNonce)
        val round2 = RustParsers.request(773, {
            int(activeHandle)
            text(peerId)
            bytes(peerRound1)
        }) {
            if (int() == 1) {
                bytes().also { require(it.size == ROUND2_BYTES) }
            } else {
                null
            }
        }
        if (round2 == null) {
            handle = 0
            cachedRound1 = null
            throw IllegalArgumentException("J-PAKE 对端证明无效")
        }
        return round2
    }

    fun deriveSessionKeys(peerRound2: ByteArray, transcriptHash: ByteArray): LanSyncSessionKeys {
        require(peerRound2.size == ROUND2_BYTES) { "J-PAKE 载荷长度无效" }
        val activeHandle = handle
        handle = 0
        cachedRound1 = null
        check(activeHandle > 0) { "J-PAKE 会话已关闭" }
        val secret = RustParsers.request(774, {
            int(activeHandle)
            bytes(peerRound2)
        }) {
            if (int() == 1) {
                bytes().also { require(it.size == GROUP_BYTES) }
            } else {
                null
            }
        }
        if (secret == null) throw IllegalArgumentException("J-PAKE 对端证明无效")
        return try {
            LanSyncCrypto.derivePairingSessionKeys(secret, transcriptHash)
        } finally {
            secret.fill(0)
        }
    }

    /** The native peer determines round ordering and binds both messages to the transcript. */
    fun exchangeOnConnection(
        peer: Int,
        peerDeviceId: String,
        peerNonce: ByteArray,
        peerRound1: ByteArray,
        hello: ByteArray,
        ack: ByteArray,
    ): LanSyncSessionKeys {
        check(handle > 0) { "J-PAKE 会话已关闭" }
        val peerRole = if (role == Role.CLIENT) Role.SERVER else Role.CLIENT
        val result = RustParsers.request(813, {
            int(peer)
            int(handle)
            text(participantId(peerRole, peerDeviceId, peerNonce))
            bytes(peerRound1)
            bytes(hello)
            bytes(ack)
        }) {
            if (int() == 0) LanSyncCrypto.decodeSessionKeys(this, true) else null
        }
        if (result == null) throw IllegalArgumentException("J-PAKE 对端证明无效或连接中断")
        handle = 0
        cachedRound1 = null
        return result
    }

    override fun close() {
        val activeHandle = handle
        handle = 0
        cachedRound1 = null
        if (activeHandle > 0 && RustParsers.available) {
            RustParsers.request(775, { int(activeHandle) }) { int() }
        }
    }

    companion object {
        private const val GROUP_BYTES = 384
        private const val SCALAR_BYTES = 32
        private const val ROUND1_BYTES = GROUP_BYTES * 4 + SCALAR_BYTES * 2
        private const val ROUND2_BYTES = GROUP_BYTES * 2 + SCALAR_BYTES

        private fun participantId(role: Role, deviceId: String, nonce: ByteArray): String =
            "raven-lan-sync/v2/${role.name}/$deviceId/${LanSyncCrypto.encodeBase64(nonce)}"
    }
}
