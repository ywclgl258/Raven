package com.raven.app.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Thrown whenever credential vault encryption or authenticated decryption fails.
 * Never silently falls back to plaintext storage.
 */
class SessionVaultException(
    message: String,
    cause: Throwable? = null,
) : SecurityException(message, cause)

/**
 * Authenticated symmetric cipher abstraction for [SessionVault].
 * Wire format: `iv[12] || aesGcmCiphertext || gcmTag[16]` (AES-256-GCM, 128-bit tag).
 */
interface VaultCipher {
    fun encrypt(plaintext: ByteArray, associatedData: ByteArray = ByteArray(0)): ByteArray
    fun decrypt(ciphertext: ByteArray, associatedData: ByteArray = ByteArray(0)): ByteArray

    companion object {
        const val TRANSFORMATION: String = "AES/GCM/NoPadding"
        const val IV_LENGTH_BYTES: Int = 12
        const val TAG_LENGTH_BITS: Int = 128
        const val TAG_LENGTH_BYTES: Int = TAG_LENGTH_BITS / 8
        const val MIN_CIPHERTEXT_BYTES: Int = IV_LENGTH_BYTES + TAG_LENGTH_BYTES
    }
}

/**
 * Hardware/OS-backed `AndroidKeyStore` AES-256-GCM cipher with zero plaintext fallback.
 * Relies on AndroidKeyStore's randomized IV generation (12-byte IV, 128-bit GCM auth tag).
 */
class AndroidKeyStoreVaultCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : VaultCipher {
    private val keyLock = Any()
    @Volatile private var cachedKey: SecretKey? = null

    private fun getOrCreateKey(): SecretKey {
        cachedKey?.let { return it }
        return synchronized(keyLock) {
            cachedKey?.let { return@synchronized it }
            try {
                val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                (store.getKey(keyAlias, null) as? SecretKey)?.let {
                    cachedKey = it
                    return@synchronized it
                }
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
                generator.generateKey().also { cachedKey = it }
            } catch (e: Exception) {
                cachedKey = null
                throw SessionVaultException("Failed to initialize AndroidKeyStore AES-256-GCM key", e)
            }
        }
    }

    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        try {
            val cipher = Cipher.getInstance(VaultCipher.TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            if (iv == null || iv.size != VaultCipher.IV_LENGTH_BYTES) {
                throw SessionVaultException("AndroidKeyStore returned invalid GCM IV length: ${iv?.size}")
            }
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            val encrypted = cipher.doFinal(plaintext)
            return iv + encrypted
        } catch (e: SessionVaultException) {
            throw e
        } catch (e: GeneralSecurityException) {
            cachedKey = null
            throw SessionVaultException("AndroidKeyStore AES-256-GCM encryption failed", e)
        } catch (e: Exception) {
            throw SessionVaultException("Unexpected error during vault encryption", e)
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
                getOrCreateKey(),
                GCMParameterSpec(VaultCipher.TAG_LENGTH_BITS, iv),
            )
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            return cipher.doFinal(ciphertext, VaultCipher.IV_LENGTH_BYTES, ciphertext.size - VaultCipher.IV_LENGTH_BYTES)
        } catch (e: GeneralSecurityException) {
            val hadCached = cachedKey != null
            cachedKey = null
            if (hadCached) {
                try {
                    getOrCreateKey()
                } catch (reinit: SessionVaultException) {
                    e.addSuppressed(reinit)
                }
            }
            throw SessionVaultException("Vault data authentication failed (tampered or key mismatch)", e)
        } catch (e: Exception) {
            throw SessionVaultException("Unexpected error during vault decryption", e)
        }
    }

    companion object {
        const val ANDROID_KEYSTORE: String = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS: String = "raven_session_vault_aes256_v1"
        private const val KEY_SIZE_BITS: Int = 256
    }
}
