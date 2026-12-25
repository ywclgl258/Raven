package com.raven.app.core.security

import com.raven.app.core.common.RustParsers
import java.math.BigInteger
import java.security.SecureRandom
import org.bouncycastle.crypto.agreement.jpake.JPAKEParticipant
import org.bouncycastle.crypto.agreement.jpake.JPAKEPrimeOrderGroups
import org.bouncycastle.crypto.agreement.jpake.JPAKERound1Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound2Payload
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.util.BigIntegers
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Bidirectional NIST-3072 J-PAKE interoperability tests between Rust (ops 772..=775) and BouncyCastle. */
class LanSyncPakeInteropTest {
    private val group = JPAKEPrimeOrderGroups.NIST_3072
    private val groupBytes = 384
    private val scalarBytes = 32
    private val round1Fields = intArrayOf(groupBytes, groupBytes, groupBytes, scalarBytes, groupBytes, scalarBytes)
    private val round2Fields = intArrayOf(groupBytes, groupBytes, scalarBytes)
    private val random = SecureRandom()

    private fun participantId(role: LanSyncPake.Role, deviceId: String, nonce: ByteArray): String =
        "raven-lan-sync/v2/${role.name}/$deviceId/${LanSyncCrypto.encodeBase64(nonce)}"

    private fun encode(widths: IntArray, vararg values: BigInteger): ByteArray {
        val out = ByteArray(widths.sum())
        var off = 0
        for (i in widths.indices) {
            BigIntegers.asUnsignedByteArray(values[i], out, off, widths[i])
            off += widths[i]
        }
        return out
    }

    private fun decode(encoded: ByteArray, widths: IntArray): Array<BigInteger> {
        var off = 0
        return Array(widths.size) { i ->
            val v = BigIntegers.fromUnsignedByteArray(encoded, off, widths[i])
            off += widths[i]
            v
        }
    }

    @Test
    fun rustClientAndBouncyCastleServerDeriveIdenticalSessionKeys() {
        assumeTrue(RustParsers.load())
        val pin = "482913"
        val transcript = ByteArray(32) { it.toByte() }
        val clientNonce = ByteArray(16) { (it + 1).toByte() }
        val serverNonce = ByteArray(16) { (it + 21).toByte() }
        val clientId = participantId(LanSyncPake.Role.CLIENT, "dev-rust", clientNonce)
        val serverId = participantId(LanSyncPake.Role.SERVER, "dev-bc", serverNonce)

        LanSyncPake(LanSyncPake.Role.CLIENT, "dev-rust", clientNonce, pin, random).use { rustClient ->
            val bcServer = JPAKEParticipant(serverId, pin.toCharArray(), group, SHA256Digest(), random)

            val rustR1 = rustClient.createRound1()
            val bcR1Obj = bcServer.createRound1PayloadToSend()
            val bcR1 = encode(
                round1Fields,
                bcR1Obj.gx1,
                bcR1Obj.gx2,
                bcR1Obj.knowledgeProofForX1[0],
                bcR1Obj.knowledgeProofForX1[1],
                bcR1Obj.knowledgeProofForX2[0],
                bcR1Obj.knowledgeProofForX2[1],
            )

            val r1Vals = decode(rustR1, round1Fields)
            bcServer.validateRound1PayloadReceived(
                JPAKERound1Payload(clientId, r1Vals[0], r1Vals[1], arrayOf(r1Vals[2], r1Vals[3]), arrayOf(r1Vals[4], r1Vals[5])),
            )
            val bcR2Obj = bcServer.createRound2PayloadToSend()
            val bcR2 = encode(round2Fields, bcR2Obj.a, bcR2Obj.knowledgeProofForX2s[0], bcR2Obj.knowledgeProofForX2s[1])

            val rustR2 = rustClient.acceptRound1("dev-bc", serverNonce, bcR1)
            val r2Vals = decode(rustR2, round2Fields)
            bcServer.validateRound2PayloadReceived(JPAKERound2Payload(clientId, r2Vals[0], arrayOf(r2Vals[1], r2Vals[2])))

            val bcSecret = BigIntegers.asUnsignedByteArray(groupBytes, bcServer.calculateKeyingMaterial())
            val bcKeys = LanSyncCrypto.derivePairingSessionKeys(bcSecret, transcript)
            val rustKeys = rustClient.deriveSessionKeys(bcR2, transcript)

            assertArrayEquals(bcKeys.sessionKey, rustKeys.sessionKey)
            assertArrayEquals(bcKeys.clientAuthTag, rustKeys.clientAuthTag)
            assertArrayEquals(bcKeys.serverAuthTag, rustKeys.serverAuthTag)
        }
    }

    @Test
    fun bouncyCastleClientAndRustServerDeriveIdenticalSessionKeys() {
        assumeTrue(RustParsers.load())
        val pin = "917305"
        val transcript = ByteArray(32) { (99 - it).toByte() }
        val clientNonce = ByteArray(16) { (it + 31).toByte() }
        val serverNonce = ByteArray(16) { (it + 51).toByte() }
        val clientId = participantId(LanSyncPake.Role.CLIENT, "dev-bc", clientNonce)
        val serverId = participantId(LanSyncPake.Role.SERVER, "dev-rust", serverNonce)

        LanSyncPake(LanSyncPake.Role.SERVER, "dev-rust", serverNonce, pin, random).use { rustServer ->
            val bcClient = JPAKEParticipant(clientId, pin.toCharArray(), group, SHA256Digest(), random)

            val bcR1Obj = bcClient.createRound1PayloadToSend()
            val bcR1 = encode(
                round1Fields,
                bcR1Obj.gx1,
                bcR1Obj.gx2,
                bcR1Obj.knowledgeProofForX1[0],
                bcR1Obj.knowledgeProofForX1[1],
                bcR1Obj.knowledgeProofForX2[0],
                bcR1Obj.knowledgeProofForX2[1],
            )
            val rustR1 = rustServer.createRound1()

            val rustR2 = rustServer.acceptRound1("dev-bc", clientNonce, bcR1)
            val r1Vals = decode(rustR1, round1Fields)
            bcClient.validateRound1PayloadReceived(
                JPAKERound1Payload(serverId, r1Vals[0], r1Vals[1], arrayOf(r1Vals[2], r1Vals[3]), arrayOf(r1Vals[4], r1Vals[5])),
            )
            val bcR2Obj = bcClient.createRound2PayloadToSend()
            val bcR2 = encode(round2Fields, bcR2Obj.a, bcR2Obj.knowledgeProofForX2s[0], bcR2Obj.knowledgeProofForX2s[1])

            val r2Vals = decode(rustR2, round2Fields)
            bcClient.validateRound2PayloadReceived(JPAKERound2Payload(serverId, r2Vals[0], arrayOf(r2Vals[1], r2Vals[2])))

            val bcSecret = BigIntegers.asUnsignedByteArray(groupBytes, bcClient.calculateKeyingMaterial())
            val bcKeys = LanSyncCrypto.derivePairingSessionKeys(bcSecret, transcript)
            val rustKeys = rustServer.deriveSessionKeys(bcR2, transcript)

            assertArrayEquals(bcKeys.sessionKey, rustKeys.sessionKey)
            assertArrayEquals(bcKeys.clientAuthTag, rustKeys.clientAuthTag)
            assertArrayEquals(bcKeys.serverAuthTag, rustKeys.serverAuthTag)
        }
    }

    @Test
    fun rejectsTamperedPayloadsAndDivergesOnWrongPin() {
        assumeTrue(RustParsers.load())
        val transcript = ByteArray(32) { 7 }
        val cn = ByteArray(16) { 1 }
        val sn = ByteArray(16) { 2 }
        LanSyncPake(LanSyncPake.Role.CLIENT, "a", cn, "123456", random).use { c ->
            LanSyncPake(LanSyncPake.Role.SERVER, "b", sn, "654321", random).use { s ->
                val r1c = c.createRound1()
                val r1s = s.createRound1()
                val r2c = c.acceptRound1("b", sn, r1s)
                val r2s = s.acceptRound1("a", cn, r1c)
                assertFalse(c.deriveSessionKeys(r2s, transcript).sessionKey.contentEquals(s.deriveSessionKeys(r2c, transcript).sessionKey))
            }
        }
        LanSyncPake(LanSyncPake.Role.CLIENT, "a", cn, "123456", random).use { c ->
            LanSyncPake(LanSyncPake.Role.SERVER, "b", sn, "123456", random).use { s ->
                val badR1 = s.createRound1().also { it[10] = (it[10].toInt() xor 1).toByte() }
                assertThrows(IllegalArgumentException::class.java) {
                    c.acceptRound1("b", sn, badR1)
                }
            }
        }
        LanSyncPake(LanSyncPake.Role.CLIENT, "a", cn, "123456", random).use { c ->
            LanSyncPake(LanSyncPake.Role.SERVER, "b", sn, "123456", random).use { s ->
                val r1c = c.createRound1()
                val r1s = s.createRound1()
                c.acceptRound1("b", sn, r1s)
                val badR2 = s.acceptRound1("a", cn, r1c).also { it[5] = (it[5].toInt() xor 1).toByte() }
                assertThrows(IllegalArgumentException::class.java) {
                    c.deriveSessionKeys(badR2, transcript)
                }
            }
        }
    }
}
