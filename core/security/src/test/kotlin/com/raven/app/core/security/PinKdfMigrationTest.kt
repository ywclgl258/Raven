package com.raven.app.core.security

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Versioned PIN KDF: legacy verifiers remain readable and upgrade lazily after a good unlock. */
class PinKdfMigrationTest {

    private val cipher = SoftwareAesGcmVaultCipher()

    private fun legacyStore(storage: VaultStorage): PrivacyLockStore = PrivacyLockStore(
        cipher = cipher,
        storage = storage,
        currentKdfVersion = PinKdf.LEGACY_VERSION,
        currentIterations = PinKdf.LEGACY_ITERATIONS,
    )

    private fun currentStore(storage: VaultStorage): PrivacyLockStore = PrivacyLockStore(
        cipher = cipher,
        storage = storage,
        currentKdfVersion = PinKdf.CURRENT_VERSION,
        currentIterations = TEST_ITERATIONS,
    )

    private fun readPinRecord(storage: VaultStorage) = Json.parseToJsonElement(readPinPlaintext(storage)).jsonObject

    private fun readPinPlaintext(storage: VaultStorage): String = String(
        cipher.decrypt(
            Base64Codec.decode(requireNotNull(storage.getString(PrivacyLockStore.KEY_PIN_RECORD))),
            PrivacyLockStore.AAD_BYTES,
        ),
        Charsets.UTF_8,
    )

    private fun kdfVersionOf(storage: VaultStorage): Int =
        readPinRecord(storage)["kdfVersion"]?.jsonPrimitive?.int ?: PinKdf.LEGACY_VERSION

    @Test
    fun `legacy v1 pin verifies and is transparently upgraded to the current kdf`() {
        val storage = InMemoryVaultStorage()
        legacyStore(storage).setPin("2580", nowMs = 111L)

        assertEquals(PinKdf.LEGACY_VERSION, kdfVersionOf(storage))

        val upgraded = currentStore(storage)
        assertTrue(upgraded.verifyPin("2580"))

        val after = readPinRecord(storage)
        assertEquals(PinKdf.CURRENT_VERSION, after.getValue("kdfVersion").jsonPrimitive.int)
        assertEquals(TEST_ITERATIONS, after.getValue("iterations").jsonPrimitive.int)
        // The upgraded record must not carry the plaintext PIN.
        assertFalse(readPinPlaintext(storage).contains("2580"))
        assertTrue(currentStore(storage).verifyPin("2580"))
    }

    @Test
    fun `a wrong legacy pin fails without rewriting the record`() {
        val storage = InMemoryVaultStorage()
        legacyStore(storage).setPin("2580", nowMs = 111L)
        val original = storage.getString(PrivacyLockStore.KEY_PIN_RECORD)

        assertFalse(currentStore(storage).verifyPin("0000"))
        assertEquals(original, storage.getString(PrivacyLockStore.KEY_PIN_RECORD))
        assertEquals(PinKdf.LEGACY_VERSION, kdfVersionOf(storage))
    }

    @Test
    fun `upgrade write failure keeps the legacy verifier valid instead of locking the user out`() {
        val backing = InMemoryVaultStorage()
        legacyStore(backing).setPin("2580", nowMs = 111L)
        val legacyRaw = backing.getString(PrivacyLockStore.KEY_PIN_RECORD)
        val failing = FailOnceStorage(backing)

        val store = currentStore(failing)
        failing.failNextPut = true
        assertTrue("verification must still succeed when the upgrade write fails", store.verifyPin("2580"))
        assertEquals("failed upgrade must leave the legacy record intact", legacyRaw, backing.getString(PrivacyLockStore.KEY_PIN_RECORD))

        // A later verification retries the upgrade and succeeds.
        assertTrue(store.verifyPin("2580"))
        assertEquals(PinKdf.CURRENT_VERSION, readPinRecord(backing).getValue("kdfVersion").jsonPrimitive.int)
    }

    @Test
    fun `current records are not rewritten on every unlock`() {
        val storage = InMemoryVaultStorage()
        val store = currentStore(storage)
        store.setPin("2580", nowMs = 111L)
        val raw = storage.getString(PrivacyLockStore.KEY_PIN_RECORD)

        assertTrue(store.verifyPin("2580"))
        assertEquals(raw, storage.getString(PrivacyLockStore.KEY_PIN_RECORD))
    }

    private class FailOnceStorage(private val delegate: VaultStorage) : VaultStorage by delegate {
        var failNextPut: Boolean = false

        override fun putString(key: String, value: String) {
            if (failNextPut) {
                failNextPut = false
                throw IllegalStateException("simulated disk write failure")
            }
            delegate.putString(key, value)
        }
    }

    private companion object {
        const val TEST_ITERATIONS = 1_000
    }
}
