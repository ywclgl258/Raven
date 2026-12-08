package com.raven.app.core.security

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure-JVM AES-256-GCM [VaultCipher] implementation using real JCA `AES/GCM/NoPadding`
 * (fresh 12-byte SecureRandom IV + 128-bit GCM auth tag + AAD).
 * Used in JVM unit tests to exercise real authenticated encryption and tamper rejection.
 */
class SoftwareAesGcmVaultCipher(
    private val secretKey: SecretKey = generateAes256Key(),
    private val random: SecureRandom = SecureRandom(),
) : VaultCipher {

    init {
        val keyBytes = secretKey.encoded
        require(keyBytes != null && keyBytes.size == 32) {
            "SoftwareAesGcmVaultCipher requires a 256-bit (32-byte) AES key"
        }
    }

    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        try {
            val iv = ByteArray(VaultCipher.IV_LENGTH_BYTES).also(random::nextBytes)
            val cipher = Cipher.getInstance(VaultCipher.TRANSFORMATION)
            cipher.init(
                Cipher.ENCRYPT_MODE,
                secretKey,
                GCMParameterSpec(VaultCipher.TAG_LENGTH_BITS, iv),
            )
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            val encrypted = cipher.doFinal(plaintext)
            return iv + encrypted
        } catch (e: GeneralSecurityException) {
            throw SessionVaultException("AES-256-GCM encryption failed", e)
        }
    }

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray {
        if (ciphertext.size < VaultCipher.MIN_CIPHERTEXT_BYTES) {
            throw SessionVaultException("Vault ciphertext is truncated or malformed")
        }
        try {
            val iv = ciphertext.copyOfRange(0, VaultCipher.IV_LENGTH_BYTES)
            val cipher = Cipher.getInstance(VaultCipher.TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey,
                GCMParameterSpec(VaultCipher.TAG_LENGTH_BITS, iv),
            )
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            return cipher.doFinal(ciphertext, VaultCipher.IV_LENGTH_BYTES, ciphertext.size - VaultCipher.IV_LENGTH_BYTES)
        } catch (e: GeneralSecurityException) {
            throw SessionVaultException("Vault data authentication failed (tampered or key mismatch)", e)
        }
    }

    companion object {
        fun generateAes256Key(): SecretKey = KeyGenerator.getInstance("AES").apply {
            init(256)
        }.generateKey()
    }
}
