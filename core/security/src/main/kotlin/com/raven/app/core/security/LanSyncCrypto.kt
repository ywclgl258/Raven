package com.raven.app.core.security

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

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
    private const val HMAC_ALGORITHM: String = "HmacSHA256"
    private const val CIPHER_TRANSFORMATION: String = "AES/GCM/NoPadding"

    private val HKDF_BLOCK = byteArrayOf(1)
    private const val HKDF_DOMAIN = "raven-lan-sync/v2"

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
        // RFC 5869 extract followed by independent, single-block SHA-256 expansions.
        val prk = hmacSha256(salt, keyMaterial)
        fun expand(purpose: String): ByteArray = hmacSha256(
            prk,
            "$HKDF_DOMAIN/$mode/$purpose".toByteArray(Charsets.UTF_8),
            transcriptHash,
            HKDF_BLOCK,
        )
        return try {
            LanSyncSessionKeys(
                sessionKey = expand("session-key"),
                clientAuthTag = expand("confirm-client"),
                serverAuthTag = expand("confirm-server"),
                trustedSharedSecret = if (issueTrustSecret) expand("peer-trust") else null,
            )
        } finally {
            prk.fill(0)
        }
    }

    fun encryptFrame(
        sessionKey: ByteArray,
        iv: ByteArray,
        aad: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        require(sessionKey.size == KEY_BYTES) { "Session key must be $KEY_BYTES bytes" }
        require(iv.size == IV_BYTES) { "GCM IV must be $IV_BYTES bytes" }
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(sessionKey, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, iv),
        )
        cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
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
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(sessionKey, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, iv),
        )
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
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
        val digest = sha256(deviceId.trim().toByteArray(Charsets.UTF_8))
        val part1 = String.format(Locale.US, "%02X%02X", digest[0].toInt() and 0xFF, digest[1].toInt() and 0xFF)
        val part2 = String.format(Locale.US, "%02X%02X", digest[2].toInt() and 0xFF, digest[3].toInt() and 0xFF)
        return "$part1-$part2"
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    fun encodeBase64(bytes: ByteArray): String = Base64Codec.encode(bytes)

    fun decodeBase64(encoded: String): ByteArray = Base64Codec.decode(encoded)

    fun sha256(vararg chunks: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        chunks.forEach(md::update)
        return md.digest()
    }

    fun gzipCompress(plaintext: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { gzip ->
            gzip.write(plaintext)
        }
        return out.toByteArray()
    }

    fun gzipDecompressBounded(compressed: ByteArray, maxPlainBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gzip ->
            var total = 0
            while (true) {
                val read = gzip.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxPlainBytes) {
                    throw IOException("解压后的同步快照超过大小限制 ($maxPlainBytes 字节)")
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toByteArray()
    }

    private fun hmacSha256(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(key, HMAC_ALGORITHM))
        parts.forEach(mac::update)
        return mac.doFinal()
    }
}
