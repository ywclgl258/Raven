package com.raven.app.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyAndWebDavStoreTest {

    @Test
    fun `privacy lock stores salted PBKDF2 hash inside encrypted cipher and verifies pins accurately`() {
        val storage = InMemoryVaultStorage()
        val cipher = SoftwareAesGcmVaultCipher()
        val store = PrivacyLockStore(cipher = cipher, storage = storage)

        assertFalse(store.hasPin())
        assertThrows(IllegalArgumentException::class.java) { store.setPin("123") }
        assertThrows(IllegalArgumentException::class.java) { store.setPin("12ab") }

        store.setPin("2580")
        assertTrue(store.hasPin())
        assertTrue(store.verifyPin("2580"))
        assertFalse(store.verifyPin("0000"))
        assertFalse(store.verifyPin("123"))

        // Plaintext PIN must never appear in persisted ciphertext
        assertFalse(storage.snapshotRawEntries().values.joinToString().contains("2580"))

        store.clearPin()
        assertFalse(store.hasPin())
        assertFalse(store.verifyPin("2580"))
    }

    @Test
    fun `privacy lock decoy PIN returns DECOY independently of MAIN and never leaks plaintext`() {
        val storage = InMemoryVaultStorage()
        val cipher = SoftwareAesGcmVaultCipher()
        val store = PrivacyLockStore(cipher = cipher, storage = storage)

        store.setPin("2580")
        assertFalse(store.hasDecoyPin())
        assertEquals(PinVerifyResult.MAIN, store.verifyPinWithResult("2580"))
        assertEquals(PinVerifyResult.INVALID, store.verifyPinWithResult("9999"))

        // Decoy PIN cannot equal main PIN
        assertThrows(IllegalArgumentException::class.java) { store.setDecoyPin("2580") }

        store.setDecoyPin("9999")
        assertTrue(store.hasDecoyPin())
        assertEquals(PinVerifyResult.MAIN, store.verifyPinWithResult("2580"))
        assertEquals(PinVerifyResult.DECOY, store.verifyPinWithResult("9999"))
        assertEquals(PinVerifyResult.INVALID, store.verifyPinWithResult("0000"))

        // Backwards-compatible verifyPin returns true ONLY for MAIN
        assertTrue(store.verifyPin("2580"))
        assertFalse(store.verifyPin("9999"))

        // Plaintext decoy PIN must never appear in storage
        assertFalse(storage.snapshotRawEntries().values.joinToString().contains("9999"))

        // Clearing decoy PIN keeps main PIN intact
        store.clearDecoyPin()
        assertFalse(store.hasDecoyPin())
        assertEquals(PinVerifyResult.MAIN, store.verifyPinWithResult("2580"))
        assertEquals(PinVerifyResult.INVALID, store.verifyPinWithResult("9999"))

        // Clearing main PIN also clears decoy PIN
        store.setDecoyPin("1357")
        assertTrue(store.hasDecoyPin())
        store.clearPin()
        assertFalse(store.hasPin())
        assertFalse(store.hasDecoyPin())
        assertEquals(PinVerifyResult.INVALID, store.verifyPinWithResult("1357"))
    }

    @Test
    fun `privacy lock cooldown uses monotonic clock, resists wall-clock manipulation, and resets safely on reboot`() {
        val storage = InMemoryVaultStorage()
        val cipher = SoftwareAesGcmVaultCipher()
        var monotonicMs = 100_000L
        val store = PrivacyLockStore(
            cipher = cipher,
            storage = storage,
            elapsedRealtimeMs = { monotonicMs },
        )

        val baseWallMs = 1_700_000_000_000L
        repeat(5) {
            store.registerFailedAttempt(nowMs = baseWallMs, maxAttempts = 5, lockoutDurationMs = 30_000L)
        }

        val locked = store.attemptState(nowMs = baseWallMs)
        assertEquals(5, locked.failedAttempts)
        assertEquals(30_000L, locked.remainingLockoutMs)
        assertEquals(baseWallMs + 30_000L, locked.lockoutUntilEpochMs)

        // Rolling system wall clock forward by 1 hour MUST NOT bypass cooldown
        val afterWallJumpForward = store.attemptState(nowMs = baseWallMs + 3_600_000L)
        assertEquals(5, afterWallJumpForward.failedAttempts)
        assertEquals(30_000L, afterWallJumpForward.remainingLockoutMs)
        assertTrue(afterWallJumpForward.lockoutUntilEpochMs > baseWallMs + 3_600_000L)

        // Rolling system wall clock backward by 1 day MUST NOT reset cooldown
        val afterWallRollback = store.attemptState(nowMs = baseWallMs - 86_400_000L)
        assertEquals(5, afterWallRollback.failedAttempts)
        assertEquals(30_000L, afterWallRollback.remainingLockoutMs)

        // Advancing real monotonic time by 10s reduces remaining lockout to 20s
        monotonicMs += 10_000L
        val partial = store.attemptState(nowMs = baseWallMs + 10_000L)
        assertEquals(20_000L, partial.remainingLockoutMs)

        // Advancing real monotonic time past 30s expires and clears lockout
        monotonicMs += 20_000L
        val expired = store.attemptState(nowMs = baseWallMs + 30_000L)
        assertEquals(0, expired.failedAttempts)
        assertEquals(0L, expired.remainingLockoutMs)
        assertEquals(0L, expired.lockoutUntilEpochMs)

        // Simulated reboot (monotonic clock resets below recordedElapsedMs) clears stale lockout safely
        monotonicMs = 500_000L
        repeat(5) {
            store.registerFailedAttempt(nowMs = baseWallMs, maxAttempts = 5, lockoutDurationMs = 30_000L)
        }
        assertTrue(store.attemptState(nowMs = baseWallMs).remainingLockoutMs > 0L)
        monotonicMs = 2_000L // rebooted
        val afterReboot = store.attemptState(nowMs = baseWallMs)
        assertEquals(0, afterReboot.failedAttempts)
        assertEquals(0L, afterReboot.remainingLockoutMs)
    }

    @Test
    fun `webdav normalization preserves raw query and fragment suffixes`() {
        val store = WebDavCredentialStore(SoftwareAesGcmVaultCipher(), InMemoryVaultStorage())
        val config = WebDavConfig(
            endpointUrl = " https://dav.example.com:8443/a%2fb///?path=folder%2F/&view=raw/ ",
            username = "alice",
            password = "test-password",
            backupPassphrase = "test-cloud-backup-passphrase",
        )
        val expectedUrl = "https://dav.example.com:8443/a%2fb?path=folder%2F/&view=raw/"
        val saved = store.save(config)
        assertEquals(expectedUrl, saved.endpointUrl)
        assertEquals(saved, store.load())

        val withFragment = config.copy(endpointUrl = "${config.endpointUrl.trim()}#hint/?")
        assertEquals("$expectedUrl#hint/?", WebDavCredentialStore.validateAndNormalize(withFragment).endpointUrl)
    }

    @Test
    fun `webdav credential store enforces https, password policy, safe filenames, and encryption`() {
        val storage = InMemoryVaultStorage()
        val cipher = SoftwareAesGcmVaultCipher()
        val store = WebDavCredentialStore(cipher = cipher, storage = storage)

        assertFalse(store.hasConfig())
        assertNull(store.load())

        // Rejects cleartext http://
        assertThrows(IllegalArgumentException::class.java) {
            store.save(
                WebDavConfig(
                    endpointUrl = "http://dav.example.com/raven/",
                    username = "alice",
                    password = "pw",
                    backupPassphrase = "strong-password-123",
                ),
            )
        }
        // Rejects path traversal filename
        assertThrows(IllegalArgumentException::class.java) {
            store.save(
                WebDavConfig(
                    endpointUrl = "https://dav.example.com/raven/",
                    username = "alice",
                    password = "pw",
                    backupPassphrase = "strong-password-123",
                    remoteFileName = "../evil.rvnbk",
                ),
            )
        }

        val saved = store.save(
            WebDavConfig(
                endpointUrl = "https://dav.example.com/raven/",
                username = "alice",
                password = "secret-dav-password",
                backupPassphrase = "test-cloud-backup-passphrase",
                remoteFileName = "my-backup.rvnbk",
                autoSyncEnabled = true,
            ),
        )
        assertEquals("https://dav.example.com/raven", saved.endpointUrl)
        assertTrue(store.hasConfig())
        assertEquals(saved, store.load())
        assertFalse(storage.snapshotRawEntries().values.joinToString().contains("secret-dav-password"))

        store.clear()
        assertFalse(store.hasConfig())
        assertNull(store.load())
    }
}
