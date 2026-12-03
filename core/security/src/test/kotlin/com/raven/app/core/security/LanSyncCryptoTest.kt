package com.raven.app.core.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom

class LanSyncCryptoTest {

    @Test
    fun `matching PIN authenticates both roles and yields a fresh session`() {
        val (client, server) = exchangePin("482910", "482910")
        val (nextClient, nextServer) = exchangePin("482910", "482910")
        try {
            assertArrayEquals(client.sessionKey, server.sessionKey)
            assertArrayEquals(client.clientAuthTag, server.clientAuthTag)
            assertArrayEquals(client.serverAuthTag, server.serverAuthTag)
            assertArrayEquals(client.trustedSharedSecret, server.trustedSharedSecret)
            assertFalse(LanSyncCrypto.constantTimeEquals(client.clientAuthTag, server.serverAuthTag))
            assertFalse(LanSyncCrypto.constantTimeEquals(client.sessionKey, nextServer.sessionKey))
            assertArrayEquals(nextClient.sessionKey, nextServer.sessionKey)
        } finally {
            listOf(client, server, nextClient, nextServer).forEach(LanSyncSessionKeys::wipe)
        }
    }

    @Test
    fun `different PIN or transcript fails mutual confirmation`() {
        val (wrongClient, server) = exchangePin("482911", "482910")
        val (changedClient, unchangedServer) = exchangePin("482910", "482910", differentTranscript = true)
        try {
            assertFalse(LanSyncCrypto.constantTimeEquals(wrongClient.clientAuthTag, server.clientAuthTag))
            assertFalse(LanSyncCrypto.constantTimeEquals(wrongClient.serverAuthTag, server.serverAuthTag))
            assertFalse(LanSyncCrypto.constantTimeEquals(changedClient.clientAuthTag, unchangedServer.clientAuthTag))
            assertFalse(LanSyncCrypto.constantTimeEquals(changedClient.serverAuthTag, unchangedServer.serverAuthTag))
        } finally {
            listOf(wrongClient, server, changedClient, unchangedServer).forEach(LanSyncSessionKeys::wipe)
        }
    }

    @Test
    fun `trusted peers require their existing secret and fresh ECDH`() {
        val clientPair = LanSyncCrypto.generateEphemeralKeyPair()
        val serverPair = LanSyncCrypto.generateEphemeralKeyPair()
        val clientEcdh = LanSyncCrypto.computeEcdhSharedSecret(clientPair.private, serverPair.public.encoded)
        val serverEcdh = LanSyncCrypto.computeEcdhSharedSecret(serverPair.private, clientPair.public.encoded)
        val transcript = LanSyncCrypto.sha256(clientPair.public.encoded, serverPair.public.encoded)
        val peerSecret = LanSyncCrypto.randomBytes(LanSyncCrypto.KEY_BYTES)
        val wrongSecret = peerSecret.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val client = LanSyncCrypto.deriveTrustedSessionKeys(clientEcdh, peerSecret, transcript)
        val server = LanSyncCrypto.deriveTrustedSessionKeys(serverEcdh, peerSecret, transcript)
        val wrong = LanSyncCrypto.deriveTrustedSessionKeys(serverEcdh, wrongSecret, transcript)
        try {
            assertArrayEquals(client.sessionKey, server.sessionKey)
            assertArrayEquals(client.serverAuthTag, server.serverAuthTag)
            assertFalse(LanSyncCrypto.constantTimeEquals(client.clientAuthTag, wrong.clientAuthTag))
            assertNull(client.trustedSharedSecret)
        } finally {
            listOf(client, server, wrong).forEach(LanSyncSessionKeys::wipe)
        }
    }

    private fun exchangePin(
        clientPin: String,
        serverPin: String,
        differentTranscript: Boolean = false,
    ): Pair<LanSyncSessionKeys, LanSyncSessionKeys> {
        val random = SecureRandom()
        val clientNonce = LanSyncCrypto.randomBytes(LanSyncCrypto.NONCE_BYTES, random)
        val serverNonce = LanSyncCrypto.randomBytes(LanSyncCrypto.NONCE_BYTES, random)
        val client = LanSyncPake(LanSyncPake.Role.CLIENT, "client", clientNonce, clientPin, random)
        val server = LanSyncPake(LanSyncPake.Role.SERVER, "server", serverNonce, serverPin, random)
        val clientRound1 = client.createRound1()
        val serverRound1 = server.createRound1()
        val clientRound2 = client.acceptRound1("server", serverNonce, serverRound1)
        val serverRound2 = server.acceptRound1("client", clientNonce, clientRound1)
        val transcript = LanSyncCrypto.sha256(clientRound1, serverRound1, clientRound2, serverRound2)
        val clientTranscript = if (differentTranscript) LanSyncCrypto.sha256(transcript) else transcript
        return client.deriveSessionKeys(serverRound2, clientTranscript) to server.deriveSessionKeys(clientRound2, transcript)
    }

    @Test
    fun `aes gcm frame encryption verifies aad and rejects tampered ciphertext`() {
        val key = LanSyncCrypto.randomBytes(LanSyncCrypto.KEY_BYTES)
        val iv = LanSyncCrypto.randomBytes(LanSyncCrypto.IV_BYTES)
        val aad = "1|5|1|c1|s1".toByteArray(Charsets.UTF_8)
        val plaintext = "Raven encrypted sync snapshot".toByteArray(Charsets.UTF_8)

        val ciphertext = LanSyncCrypto.encryptFrame(key, iv, aad, plaintext)
        val decrypted = LanSyncCrypto.decryptFrame(key, iv, aad, ciphertext)
        assertArrayEquals(plaintext, decrypted)

        val wrongAad = "1|5|2|c1|s1".toByteArray(Charsets.UTF_8)
        assertThrows(GeneralSecurityException::class.java) {
            LanSyncCrypto.decryptFrame(key, iv, wrongAad, ciphertext)
        }

        val tampered = ciphertext.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 0xFF).toByte() }
        assertThrows(GeneralSecurityException::class.java) {
            LanSyncCrypto.decryptFrame(key, iv, aad, tampered)
        }
    }

    @Test
    fun `bounded gzip decompression protects against oversized bombs and validates pin formatting`() {
        val sample = ("Raven-Sync-Chunk-" + "A".repeat(200)).toByteArray(Charsets.UTF_8)
        val compressed = LanSyncCrypto.gzipCompress(sample)
        assertArrayEquals(sample, LanSyncCrypto.gzipDecompressBounded(compressed, maxPlainBytes = 4096))

        assertThrows(IOException::class.java) {
            LanSyncCrypto.gzipDecompressBounded(compressed, maxPlainBytes = 32)
        }

        val pin = LanSyncCrypto.generatePairingPin()
        assertEquals(6, pin.length)
        assertTrue(pin.all { it in '0'..'9' })
        assertTrue(LanSyncCrypto.deviceFingerprint("abc").matches(Regex("^[0-9A-F]{4}-[0-9A-F]{4}$")))
    }
}
