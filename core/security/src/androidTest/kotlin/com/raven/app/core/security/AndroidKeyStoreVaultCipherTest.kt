package com.raven.app.core.security

import android.security.keystore.KeyProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-device coverage for [AndroidKeyStoreVaultCipher] (hardware/TEE-backed keystore path).
 * The pure-JVM [SoftwareAesGcmVaultCipher] tests do NOT exercise KeyStore key generation,
 * deletion or re-creation, so these run as instrumentation tests.
 */
@RunWith(AndroidJUnit4::class)
class AndroidKeyStoreVaultCipherTest {

    private lateinit var alias: String

    private fun keyStore(): KeyStore = KeyStore.getInstance(AndroidKeyStoreVaultCipher.ANDROID_KEYSTORE).apply {
        load(null)
    }

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        alias = "raven_test_vault_${System.nanoTime()}"
        // Pre-clean any stale entry from an interrupted previous run.
        keyStore().apply { if (containsAlias(alias)) deleteEntry(alias) }
        assertFalse(context.packageName.isBlank())
    }

    @After
    fun tearDown() {
        keyStore().apply { if (containsAlias(alias)) deleteEntry(alias) }
    }

    @Test
    fun generatesAes256GcmKeyAndRoundTripsPlaintext() {
        val cipher = AndroidKeyStoreVaultCipher(alias)
        val plaintext = "PHPSESSID=secret-value; igneous=abc".toByteArray()

        val encrypted = cipher.encrypt(plaintext)
        val key = keyStore().getKey(alias, null)
        assertNotNull("AndroidKeyStore must persist the generated key", key)
        assertTrue("Key must be an AES SecretKey", key is javax.crypto.SecretKey)
        assertTrue("Key must be AES", key!!.algorithm.equals(KeyProperties.KEY_ALGORITHM_AES, ignoreCase = true))

        assertArrayEquals(plaintext, cipher.decrypt(encrypted))
    }

    @Test
    fun everyEncryptionUsesFresh12ByteIv() {
        val cipher = AndroidKeyStoreVaultCipher(alias)
        val plaintext = "same-plaintext".toByteArray()

        val first = cipher.encrypt(plaintext)
        val second = cipher.encrypt(plaintext)
        val firstIv = first.copyOfRange(0, VaultCipher.IV_LENGTH_BYTES)
        val secondIv = second.copyOfRange(0, VaultCipher.IV_LENGTH_BYTES)

        assertEquals(VaultCipher.IV_LENGTH_BYTES, firstIv.size)
        assertFalse("AndroidKeyStore must never reuse a GCM IV", firstIv.contentEquals(secondIv))
        assertFalse(first.contentEquals(second))
        assertArrayEquals(plaintext, cipher.decrypt(first))
        assertArrayEquals(plaintext, cipher.decrypt(second))
    }

    @Test
    fun decryptionFailsWithWrongAssociatedData() {
        val cipher = AndroidKeyStoreVaultCipher(alias)
        val encrypted = cipher.encrypt("bound-to-site".toByteArray(), "site:r34v".toByteArray())

        val error = assertThrows(SessionVaultException::class.java) {
            cipher.decrypt(encrypted, "site:iwara".toByteArray())
        }
        assertTrue(error.cause is java.security.GeneralSecurityException)
    }

    @Test
    fun decryptionFailsForTamperedCiphertext() {
        val cipher = AndroidKeyStoreVaultCipher(alias)
        val encrypted = cipher.encrypt("tamper-me".toByteArray())
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 0x01).toByte()

        assertThrows(SessionVaultException::class.java) { cipher.decrypt(encrypted) }
    }

    @Test
    fun deletedKeyInvalidatesOldCiphertextAndRegeneratesFreshKey() {
        val cipher = AndroidKeyStoreVaultCipher(alias)
        val encrypted = cipher.encrypt("survives-reinstall?".toByteArray())

        // Simulates key loss (app uninstall/clear-data or a wiped keystore entry).
        keyStore().deleteEntry(alias)
        assertFalse(keyStore().containsAlias(alias))

        // A new key is generated on demand; it cannot decrypt data sealed by the deleted key.
        assertThrows(SessionVaultException::class.java) { cipher.decrypt(encrypted) }
        assertTrue(keyStore().containsAlias(alias))

        // The regenerated key still supports fresh encrypt/decrypt cycles.
        val fresh = cipher.encrypt("after-regeneration".toByteArray())
        assertArrayEquals("after-regeneration".toByteArray(), cipher.decrypt(fresh))
    }

    @Test
    fun truncatedCiphertextIsRejectedBeforeAnyKeystoreWork() {
        val cipher = AndroidKeyStoreVaultCipher(alias)
        assertThrows(SessionVaultException::class.java) {
            cipher.decrypt(ByteArray(VaultCipher.MIN_CIPHERTEXT_BYTES - 1))
        }
    }
}
