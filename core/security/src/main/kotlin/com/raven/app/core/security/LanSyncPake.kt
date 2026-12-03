package com.raven.app.core.security

import org.bouncycastle.crypto.CryptoException
import org.bouncycastle.crypto.agreement.jpake.JPAKEParticipant
import org.bouncycastle.crypto.agreement.jpake.JPAKEPrimeOrderGroups
import org.bouncycastle.crypto.agreement.jpake.JPAKERound1Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound2Payload
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.util.BigIntegers
import java.math.BigInteger
import java.security.SecureRandom

/** One Bouncy Castle J-PAKE exchange. The caller confirms both role-specific tags before data use. */
class LanSyncPake(
    private val role: Role,
    deviceId: String,
    nonce: ByteArray,
    pin: String,
    random: SecureRandom,
) {
    enum class Role { CLIENT, SERVER }

    private val participant: JPAKEParticipant
    private lateinit var peerId: String

    init {
        require(LanSyncCrypto.isPairingPin(pin))
        val password = pin.toCharArray()
        try {
            participant = JPAKEParticipant(participantId(role, deviceId, nonce), password, GROUP, SHA256Digest(), random)
        } finally {
            password.fill('\u0000')
        }
    }

    fun createRound1(): ByteArray {
        val round = participant.createRound1PayloadToSend()
        val proof1 = round.knowledgeProofForX1
        val proof2 = round.knowledgeProofForX2
        return encode(ROUND1_FIELDS, round.gx1, round.gx2, proof1[0], proof1[1], proof2[0], proof2[1])
    }

    fun acceptRound1(peerDeviceId: String, peerNonce: ByteArray, peerRound1: ByteArray): ByteArray {
        val peerRole = if (role == Role.CLIENT) Role.SERVER else Role.CLIENT
        peerId = participantId(peerRole, peerDeviceId, peerNonce)
        val values = decode(peerRound1, ROUND1_FIELDS)
        validate {
            participant.validateRound1PayloadReceived(
                JPAKERound1Payload(peerId, values[0], values[1], arrayOf(values[2], values[3]), arrayOf(values[4], values[5])),
            )
        }
        val round = participant.createRound2PayloadToSend()
        val proof = round.knowledgeProofForX2s
        return encode(ROUND2_FIELDS, round.a, proof[0], proof[1])
    }

    fun deriveSessionKeys(peerRound2: ByteArray, transcriptHash: ByteArray): LanSyncSessionKeys {
        val values = decode(peerRound2, ROUND2_FIELDS)
        validate {
            participant.validateRound2PayloadReceived(JPAKERound2Payload(peerId, values[0], arrayOf(values[1], values[2])))
        }
        val secret = BigIntegers.asUnsignedByteArray(GROUP_BYTES, participant.calculateKeyingMaterial())
        return try {
            LanSyncCrypto.derivePairingSessionKeys(secret, transcriptHash)
        } finally {
            secret.fill(0)
        }
    }

    private inline fun validate(block: () -> Unit) {
        try {
            block()
        } catch (e: CryptoException) {
            throw IllegalArgumentException("J-PAKE 对端证明无效", e)
        }
    }

    companion object {
        private val GROUP = JPAKEPrimeOrderGroups.NIST_3072
        private const val GROUP_BYTES = 384
        private const val SCALAR_BYTES = 32
        private val ROUND1_FIELDS = intArrayOf(GROUP_BYTES, GROUP_BYTES, GROUP_BYTES, SCALAR_BYTES, GROUP_BYTES, SCALAR_BYTES)
        private val ROUND2_FIELDS = intArrayOf(GROUP_BYTES, GROUP_BYTES, SCALAR_BYTES)

        private fun participantId(role: Role, deviceId: String, nonce: ByteArray): String =
            "raven-lan-sync/v2/${role.name}/$deviceId/${LanSyncCrypto.encodeBase64(nonce)}"

        private fun encode(widths: IntArray, vararg values: BigInteger): ByteArray {
            val encoded = ByteArray(widths.sum())
            var offset = 0
            for (index in widths.indices) {
                val width = widths[index]
                BigIntegers.asUnsignedByteArray(values[index], encoded, offset, width)
                offset += width
            }
            return encoded
        }

        private fun decode(encoded: ByteArray, widths: IntArray): Array<BigInteger> {
            require(encoded.size == widths.sum()) { "J-PAKE 载荷长度无效" }
            var offset = 0
            return Array(widths.size) { index ->
                val width = widths[index]
                val value = BigIntegers.fromUnsignedByteArray(encoded, offset, width)
                offset += width
                val valid = if (width == SCALAR_BYTES) value < GROUP.q else value.signum() > 0 && value < GROUP.p
                require(valid) { "J-PAKE 参数超出范围" }
                value
            }
        }
    }
}
