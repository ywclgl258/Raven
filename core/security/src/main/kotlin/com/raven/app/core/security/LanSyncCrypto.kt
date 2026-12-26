package com.raven.app.core.security

import com.raven.app.core.common.RustParsers
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import javax.crypto.KeyAgreement

/** Ephemeral keys and role-specific confirmation tags for one LAN sync session. */
class LanSyncSessionKeys internal constructor(
    val sessionKey: ByteArray,
    val clientAuthTag: ByteArray,
    val serverAuthTag: ByteArray,
    val trustedSharedSecret: ByteArray?,
) {
    fun wipe() {
        sessionKey.fill(0)
        clientAuthTag.fill(0)
        serverAuthTag.fill(0)
        trustedSharedSecret?.fill(0)
    }
}

/** Cryptographic primitives for authenticated, end-to-end encrypted LAN sync. */
object LanSyncCrypto {

    const val EC_CURVE: String = "secp256r1"
    const val KEY_BYTES: Int = 32
    const val IV_BYTES: Int = 12
    const val NONCE_BYTES: Int = 16
    const val GCM_TAG_BITS: Int = 128
    const val GCM_TAG_BYTES: Int = GCM_TAG_BITS / 8
    const val PIN_LENGTH: Int = 6
    const val MAX_EC_PUBLIC_KEY_BYTES: Int = 256

    private class NativeSessionKeys(
        val sessionKey: ByteArray,
        val clientAuthTag: ByteArray,
        val serverAuthTag: ByteArray,
        val hasTrust: Int,
        val trustedSharedSecret: ByteArray,
    )

    private class NativeBytesResult(val ok: Int, val value: ByteArray?, val message: String?)

    fun generateEphemeralKeyPair(random: SecureRandom = SecureRandom()): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec(EC_CURVE), random)
        return kpg.generateKeyPair()
    }

    private fun decodePublicKey(encoded: ByteArray): PublicKey {
        require(encoded.isNotEmpty() && encoded.size <= MAX_EC_PUBLIC_KEY_BYTES) {
            "无效的 ECDH 公钥长度"
        }
        val factory = KeyFactory.getInstance("EC")
        return factory.generatePublic(X509EncodedKeySpec(encoded))
    }

    fun computeEcdhSharedSecret(privateKey: PrivateKey, peerPublicKeyBytes: ByteArray): ByteArray {
        val peerPublicKey = decodePublicKey(peerPublicKeyBytes)
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(peerPublicKey, true)
        return agreement.generateSecret()
    }

    fun isPairingPin(pin: String): Boolean = pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }

    fun deriveTrustedSessionKeys(
        ecdhSecret: ByteArray,
        trustedSecret: ByteArray,
        transcriptHash: ByteArray,
    ): LanSyncSessionKeys {
        require(ecdhSecret.size == KEY_BYTES && trustedSecret.size == KEY_BYTES)
        return deriveSessionKeys(trustedSecret, ecdhSecret, transcriptHash, "trusted-ecdh", issueTrustSecret = false)
    }

    internal fun derivePairingSessionKeys(
        pakeSecret: ByteArray,
        transcriptHash: ByteArray,
    ): LanSyncSessionKeys =
        deriveSessionKeys(transcriptHash, pakeSecret, transcriptHash, "pin-jpake", issueTrustSecret = true)

    private fun deriveSessionKeys(
        salt: ByteArray,
        keyMaterial: ByteArray,
        transcriptHash: ByteArray,
        mode: String,
        issueTrustSecret: Boolean,
    ): LanSyncSessionKeys {
        require(transcriptHash.size == KEY_BYTES)
        // RFC 5869 extract followed by independent, single-block SHA-256 expansions in Rust.
        val result = RustParsers.cryptoRequest(765, {
            bytes(salt)
            bytes(keyMaterial)
            bytes(transcriptHash)
            text(mode)
            flag(issueTrustSecret)
        }) {
            decodeSessionKeys(this, issueTrustSecret)
        }
        return checkNotNull(result) { "Rust LAN sync crypto (op 765) unavailable" }
    }

    internal fun decodeSessionKeys(frame: RustParsers.Frame, issueTrustSecret: Boolean): LanSyncSessionKeys {
        val result = with(frame) { NativeSessionKeys(bytes(), bytes(), bytes(), int(), bytes()) }
        require(result.sessionKey.size == KEY_BYTES) { "Invalid session key length" }
        require(result.clientAuthTag.size == KEY_BYTES) { "Invalid client auth tag length" }
        require(result.serverAuthTag.size == KEY_BYTES) { "Invalid server auth tag length" }
        require(result.hasTrust == if (issueTrustSecret) 1 else 0) { "Invalid trust flag" }
        if (issueTrustSecret) {
            require(result.trustedSharedSecret.size == KEY_BYTES) { "Invalid peer trust secret length" }
        } else {
            require(result.trustedSharedSecret.isEmpty()) { "Unexpected peer trust secret" }
        }
        return LanSyncSessionKeys(
            sessionKey = result.sessionKey,
            clientAuthTag = result.clientAuthTag,
            serverAuthTag = result.serverAuthTag,
            trustedSharedSecret = result.trustedSharedSecret.takeIf { issueTrustSecret },
        )
    }

    fun encryptFrame(
        sessionKey: ByteArray,
        iv: ByteArray,
        aad: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        require(sessionKey.size == KEY_BYTES) { "Session key must be $KEY_BYTES bytes" }
        require(iv.size == IV_BYTES) { "GCM IV must be $IV_BYTES bytes" }
        val result = RustParsers.cryptoRequest(766, {
            bytes(sessionKey)
            bytes(iv)
            bytes(aad)
            bytes(plaintext)
        }) {
            val ok = int()
            if (ok == 1) NativeBytesResult(1, bytes(), null) else NativeBytesResult(0, null, text())
        }
        if (result == null) throw IllegalStateException("Rust LAN sync crypto (op 766) unavailable")
        if (result.ok != 1) {
            val message = result.message
            throw GeneralSecurityException(if (message != null) message else "Frame encryption failed")
        }
        val ciphertext = result.value
        if (ciphertext == null) throw GeneralSecurityException("Frame encryption failed")
        return ciphertext
    }

    fun decryptFrame(
        sessionKey: ByteArray,
        iv: ByteArray,
        aad: ByteArray,
        ciphertext: ByteArray,
    ): ByteArray {
        require(sessionKey.size == KEY_BYTES) { "Session key must be $KEY_BYTES bytes" }
        require(iv.size == IV_BYTES) { "GCM IV must be $IV_BYTES bytes" }
        require(ciphertext.size >= GCM_TAG_BYTES) { "密文长度不足" }
        val result = RustParsers.cryptoRequest(767, {
            bytes(sessionKey)
            bytes(iv)
            bytes(aad)
            bytes(ciphertext)
        }) {
            val ok = int()
            if (ok == 1) NativeBytesResult(1, bytes(), null) else NativeBytesResult(0, null, text())
        }
        if (result == null) throw IllegalStateException("Rust LAN sync crypto (op 767) unavailable")
        if (result.ok != 1) {
            val message = result.message
            throw GeneralSecurityException(if (message != null) message else "Frame authentication failed")
        }
        val plaintext = result.value
        if (plaintext == null) throw GeneralSecurityException("Frame authentication failed")
        return plaintext
    }

    fun randomBytes(length: Int, random: SecureRandom = SecureRandom()): ByteArray =
        ByteArray(length).also(random::nextBytes)

    fun generatePairingPin(random: SecureRandom = SecureRandom()): String {
        val code = random.nextInt(1_000_000)
        return String.format(Locale.US, "%06d", code)
    }

    fun generateDeviceId(random: SecureRandom = SecureRandom()): String {
        val raw = randomBytes(8, random)
        return raw.joinToString(separator = "") { b -> String.format(Locale.US, "%02x", b.toInt() and 0xFF) }
    }

    fun deviceFingerprint(deviceId: String): String {
        val fingerprint = RustParsers.request(770, {
            int(1)
            text(deviceId.trim())
        }) { text() }
        if (fingerprint == null) throw IllegalStateException("Rust LAN sync digest (op 770) unavailable")
        return fingerprint
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        val equal = RustParsers.request(770, {
            int(2)
            bytes(a)
            bytes(b)
        }) { flag() }
        if (equal == null) throw IllegalStateException("Rust LAN sync digest (op 770) unavailable")
        return equal
    }

    fun encodeBase64(bytes: ByteArray): String = Base64Codec.encode(bytes)

    fun decodeBase64(encoded: String): ByteArray = Base64Codec.decode(encoded)

    fun sha256(vararg chunks: ByteArray): ByteArray {
        val digest = RustParsers.request(770, {
            int(0)
            int(chunks.size)
            chunks.forEach { bytes(it) }
        }) { bytes() }
        if (digest == null) throw IllegalStateException("Rust LAN sync digest (op 770) unavailable")
        require(digest.size == KEY_BYTES) { "Invalid SHA-256 result" }
        return digest
    }

    fun gzipCompress(plaintext: ByteArray): ByteArray {
        val result = RustParsers.cryptoRequest(768, {
            bytes(plaintext)
        }) {
            val ok = int()
            if (ok == 1) NativeBytesResult(1, bytes(), null) else NativeBytesResult(0, null, text())
        }
        if (result == null) throw IllegalStateException("Rust LAN sync gzip (op 768) unavailable")
        if (result.ok != 1) {
            val message = result.message
            throw IOException(if (message != null) message else "GZIP compression failed")
        }
        val compressed = result.value
        if (compressed == null) throw IOException("GZIP compression failed")
        return compressed
    }

    fun gzipDecompressBounded(compressed: ByteArray, maxPlainBytes: Int): ByteArray {
        val result = RustParsers.cryptoRequest(769, {
            int(maxPlainBytes)
            bytes(compressed)
        }) {
            val ok = int()
            if (ok == 1) NativeBytesResult(1, bytes(), null) else NativeBytesResult(0, null, text())
        }
        if (result == null) throw IllegalStateException("Rust LAN sync gzip (op 769) unavailable")
        if (result.ok != 1) {
            val message = result.message
            throw IOException(if (message != null) message else "GZIP decompression failed")
        }
        val plaintext = result.value
        if (plaintext == null) throw IOException("GZIP decompression failed")
        return plaintext
    }
}
