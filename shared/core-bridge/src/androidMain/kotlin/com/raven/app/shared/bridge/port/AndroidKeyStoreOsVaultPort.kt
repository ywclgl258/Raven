package com.raven.app.shared.bridge.port

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AndroidKeyStore-backed [OsVaultPort] sharing the exact v1 key alias (`raven_session_vault_aes256_v1`)
 * and AES-256-GCM wire format (`iv[12] || ct || tag[16]`) so upgrade installs preserve all cookies,
 * WebDAV credentials, and PIN records without re-encryption.
 */
class AndroidKeyStoreOsVaultPort(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : OsVaultPort {
    private val keyLock = Any()

    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            if (iv == null || iv.size != IV_LENGTH_BYTES) {
                throw SecurityException("AndroidKeyStore returned invalid GCM IV length: ${iv?.size}")
            }
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            return iv + cipher.doFinal(plaintext)
        } catch (e: SecurityException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw SecurityException("AndroidKeyStore AES-256-GCM encryption failed", e)
        }
    }

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray {
        if (ciphertext.size < MIN_CIPHERTEXT_BYTES) {
            throw SecurityException("Vault ciphertext is truncated or malformed")
        }
        try {
            val iv = ciphertext.copyOfRange(0, IV_LENGTH_BYTES)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_LENGTH_BITS, iv))
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            return cipher.doFinal(ciphertext, IV_LENGTH_BYTES, ciphertext.size - IV_LENGTH_BYTES)
        } catch (e: GeneralSecurityException) {
            throw SecurityException("Vault data authentication failed (tampered or key mismatch)", e)
        }
    }

    private fun getOrCreateKey(): SecretKey = synchronized(keyLock) {
        try {
            val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (store.getKey(keyAlias, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setKeySize(KEY_SIZE_BITS)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
            generator.init(spec)
            generator.generateKey()
        } catch (e: GeneralSecurityException) {
            throw SecurityException("Failed to initialize AndroidKeyStore AES-256-GCM key", e)
        }
    }

    companion object {
        const val ANDROID_KEYSTORE: String = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS: String = "raven_session_vault_aes256_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val IV_LENGTH_BYTES = 12
        private const val TAG_LENGTH_BITS = 128
        private const val TAG_LENGTH_BYTES = TAG_LENGTH_BITS / 8
        private const val MIN_CIPHERTEXT_BYTES = IV_LENGTH_BYTES + TAG_LENGTH_BYTES
    }
}
