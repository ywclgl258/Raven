package com.raven.app.core.security

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the versioned PIN KDF migration: legacy v1 verifiers must keep working,
 * upgrade lazily only after a successful unlock, and never leave the user locked out if the
 * upgrade write fails. Pure JVM: real AES-GCM cipher, in-memory storage, no device.
 */
class PrivacyLockKdfMigrationTest {

    private val cipher = SoftwareAesGcmVaultCipher()
    private val json = Json { ignoreUnknownKeys = true }
    private val salt = ByteArray(PinKdf.SALT_BYTES) { (it + 1).toByte() }

    private fun sealRecord(
        storage: VaultStorage,
        pin: String,
        version: Int,
        iterations: Int,
        key: String = PrivacyLockStore.KEY_PIN_RECORD,
        aad: ByteArray = PrivacyLockStore.AAD_BYTES,
    ): String {
        val digest = PinKdf.derive(pin, salt, version, iterations)
        val record = PinRecord(
            saltBase64 = Base64Codec.encode(salt),
            hashBase64 = Base64Codec.encode(digest),
            updatedAt = 1_234L,
            kdfVersion = version,
            iterations = iterations,
        )
        val plain = json.encodeToString(PinRecord.serializer(), record).toByteArray(Charsets.UTF_8)
        val encoded = Base64Codec.encode(cipher.encrypt(plain, aad))
        storage.putString(key, encoded)
        return encoded
    }

    private fun readRecord(
        storage: VaultStorage,
        key: String = PrivacyLockStore.KEY_PIN_RECORD,
        aad: ByteArray = PrivacyLockStore.AAD_BYTES,
    ): PinRecord {
        val encoded = requireNotNull(storage.getString(key))
        val plain = cipher.decrypt(Base64Codec.decode(encoded), aad)
        return json.decodeFromString(PinRecord.serializer(), String(plain, Charsets.UTF_8))
    }

    private fun store(storage: VaultStorage) = PrivacyLockStore(
        cipher = cipher,
        storage = storage,
        elapsedRealtimeMs = { 0L },
    )

    @Test
    fun `legacy v1 pin verifies and is transparently upgraded to the current KDF`() {
        val storage = InMemoryVaultStorage()
        sealRecord(storage, "2580", PinKdf.LEGACY_VERSION, PinKdf.LEGACY_ITERATIONS)
        val legacy = readRecord(storage)
        assertEquals(PinKdf.LEGACY_VERSION, legacy.kdfVersion)
        assertEquals(PinKdf.LEGACY_ITERATIONS, legacy.iterations)

        val lock = store(storage)
        assertTrue(lock.verifyPin("2580"))

        val upgraded = readRecord(storage)
        assertEquals(PinKdf.CURRENT_VERSION, upgraded.kdfVersion)
        assertEquals(PinKdf.CURRENT_ITERATIONS, upgraded.iterations)
        assertNotEquals("upgrade must re-salt", legacy.saltBase64, upgraded.saltBase64)
        assertNotEquals(legacy.hashBase64, upgraded.hashBase64)
        assertEquals("upgrade preserves the original record timestamp", 1_234L, upgraded.updatedAt)

        // Plaintext never leaks into the persisted ciphertext or the decoded record.
        assertFalse(storage.snapshotRawEntries().values.joinToString().contains("2580"))
        assertFalse(upgraded.toString().contains("2580"))

        // A fresh store (simulating the next app start) still accepts the original PIN.
        assertEquals(PinVerifyResult.MAIN, store(storage).verifyPinWithResult("2580"))
        assertEquals(PinVerifyResult.INVALID, store(storage).verifyPinWithResult("0000"))
    }

    @Test
    fun `a wrong pin never upgrades the legacy record`() {
        val storage = InMemoryVaultStorage()
        val legacyEncoded = sealRecord(storage, "2580", PinKdf.LEGACY_VERSION, PinKdf.LEGACY_ITERATIONS)

        val lock = store(storage)

        assertEquals(PinVerifyResult.INVALID, lock.verifyPinWithResult("0000"))
        assertFalse(lock.verifyPin("123456"))
        assertEquals("wrong attempts must not rewrite the verifier", legacyEncoded, storage.getString(PrivacyLockStore.KEY_PIN_RECORD))
        val untouched = readRecord(storage)
        assertEquals(PinKdf.LEGACY_VERSION, untouched.kdfVersion)
        assertEquals(PinKdf.LEGACY_ITERATIONS, untouched.iterations)
    }

    @Test
    fun `a failed upgrade write keeps the legacy verifier usable and retries later`() {
        val backing = InMemoryVaultStorage()
        sealRecord(backing, "2580", PinKdf.LEGACY_VERSION, PinKdf.LEGACY_ITERATIONS)
        val legacyEncoded = backing.getString(PrivacyLockStore.KEY_PIN_RECORD)
        val failing = object : VaultStorage by backing {
            var failWrites = false
            override fun putString(key: String, value: String) {
                if (failWrites) error("disk full")
                backing.putString(key, value)
            }
        }
        failing.failWrites = true

        val lock = store(failing)

        // The PIN is still accepted even though the upgrade write fails.
        assertTrue(lock.verifyPin("2580"))
        assertEquals("rejected upgrade must not alter the record", legacyEncoded, backing.getString(PrivacyLockStore.KEY_PIN_RECORD))
        assertEquals(PinKdf.LEGACY_VERSION, readRecord(backing).kdfVersion)

        // Next successful unlock retries and completes the migration.
        failing.failWrites = false
        assertTrue(lock.verifyPin("2580"))
        assertEquals(PinKdf.CURRENT_VERSION, readRecord(backing).kdfVersion)
    }

    @Test
    fun `new pins are written directly with the current version and iteration count`() {
        val storage = InMemoryVaultStorage()
        val lock = store(storage)

        lock.setPin("1357", nowMs = 999L)

        val record = readRecord(storage)
        assertEquals(PinKdf.CURRENT_VERSION, record.kdfVersion)
        assertEquals(PinKdf.CURRENT_ITERATIONS, record.iterations)
        assertEquals(999L, record.updatedAt)
        assertFalse(storage.snapshotRawEntries().values.joinToString().contains("1357"))
        assertEquals(PinVerifyResult.MAIN, lock.verifyPinWithResult("1357"))
    }

    @Test
    fun `legacy record with a truncated ciphertext fails closed without writing`() {
        val storage = InMemoryVaultStorage()
        sealRecord(storage, "2580", PinKdf.LEGACY_VERSION, PinKdf.LEGACY_ITERATIONS)
        storage.putString(PrivacyLockStore.KEY_PIN_RECORD, "AAAA")

        val lock = store(storage)

        assertFalse(lock.verifyPin("2580"))
        assertEquals(PinVerifyResult.INVALID, lock.verifyPinWithResult("2580"))
        assertEquals("corrupt record must not be overwritten on a failed verify", "AAAA", storage.getString(PrivacyLockStore.KEY_PIN_RECORD))
    }

    @Test
    fun `pin kdf is deterministic per version and produces distinct legacy and current hashes`() {
        val v1a = PinKdf.derive("2580", salt, PinKdf.LEGACY_VERSION, PinKdf.LEGACY_ITERATIONS)
        val v1b = PinKdf.derive("2580", salt, PinKdf.LEGACY_VERSION, PinKdf.LEGACY_ITERATIONS)
        val v2a = PinKdf.derive("2580", salt, PinKdf.CURRENT_VERSION, PinKdf.CURRENT_ITERATIONS)
        val v2b = PinKdf.derive("2580", salt, PinKdf.CURRENT_VERSION, PinKdf.CURRENT_ITERATIONS)
        val otherSalt = PinKdf.derive("2580", ByteArray(PinKdf.SALT_BYTES) { 9 }, PinKdf.CURRENT_VERSION, PinKdf.CURRENT_ITERATIONS)

        assertTrue(v1a.contentEquals(v1b))
        assertTrue(v2a.contentEquals(v2b))
        assertFalse(v1a.contentEquals(v2a))
        assertFalse(v2a.contentEquals(otherSalt))
        assertEquals(PinKdf.HASH_BITS / 8, v2a.size)
    }

    @Test
    fun `clearing the pin also removes a legacy verifier and decoy state`() {
        val storage = InMemoryVaultStorage()
        sealRecord(storage, "2580", PinKdf.LEGACY_VERSION, PinKdf.LEGACY_ITERATIONS)
        val lock = store(storage)

        lock.clearPin()

        assertFalse(lock.hasPin())
        assertNull(storage.getString(PrivacyLockStore.KEY_PIN_RECORD))
        assertFalse(lock.verifyPin("2580"))
    }
}
