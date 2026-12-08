package com.raven.app.core.security

import android.content.Context
import android.os.SystemClock
import com.raven.app.core.common.log.RavenLog
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Outcome of verifying a candidate PIN against main and optional decoy/guest PINs. */
enum class PinVerifyResult {
    MAIN,
    DECOY,
    INVALID,
}

/**
 * Encrypted local PIN lock credential store backed by [VaultCipher] (AndroidKeyStore AES-256-GCM).
 *
 * Stores salted PBKDF2-HMAC digests only — never plaintext PINs and never included in backups
 * or [SessionVault.clearAll]. Supports an optional secondary decoy/guest PIN stored under an
 * independent key and AAD (also strictly excluded from backups).
 *
 * KDF records are versioned: legacy v1 verifiers stay readable and are transparently re-derived
 * with the current KDF after a successful unlock. A failed re-derivation/write is logged and never
 * blocks the user — the old record is left in place.
 */
class PrivacyLockStore(
    private val cipher: VaultCipher,
    private val storage: VaultStorage,
    private val random: SecureRandom = SecureRandom(),
    private val elapsedRealtimeMs: () -> Long = defaultJvmElapsedRealtimeMs,
    private val currentKdfVersion: Int = PinKdf.CURRENT_VERSION,
    private val currentIterations: Int = PinKdf.CURRENT_ITERATIONS,
) {
    constructor(
        context: Context,
        prefsName: String = DEFAULT_PREFS_NAME,
        keyAlias: String = AndroidKeyStoreVaultCipher.DEFAULT_KEY_ALIAS,
        commitWrites: Boolean = false,
    ) : this(
        cipher = AndroidKeyStoreVaultCipher(keyAlias),
        storage = SharedPreferencesVaultStorage(
            context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE),
            commitWrites = commitWrites,
        ),
        elapsedRealtimeMs = SystemClock::elapsedRealtime,
    )

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }
    private val attempts = PinAttemptTracker(cipher, storage, elapsedRealtimeMs)

    fun hasPin(): Boolean = synchronized(lock) {
        storage.getString(KEY_PIN_RECORD) != null
    }

    fun hasDecoyPin(): Boolean = synchronized(lock) {
        storage.getString(KEY_DECOY_PIN_RECORD) != null
    }

    fun setPin(pin: String, nowMs: Long = System.currentTimeMillis()) {
        require(isValidPinFormat(pin)) { "PIN 必须为 4 到 8 位数字" }
        if (verifyStoredRecord(pin, KEY_DECOY_PIN_RECORD, DECOY_AAD_BYTES)) {
            clearDecoyPin()
        }
        writePinRecord(pin, nowMs, KEY_PIN_RECORD, AAD_BYTES)
        clearAttempts()
    }

    fun setDecoyPin(pin: String, nowMs: Long = System.currentTimeMillis()) {
        require(isValidPinFormat(pin)) { "访客 PIN 必须为 4 到 8 位数字" }
        require(!verifyStoredRecord(pin, KEY_PIN_RECORD, AAD_BYTES)) {
            "访客 PIN 不能与主 PIN 相同"
        }
        writePinRecord(pin, nowMs, KEY_DECOY_PIN_RECORD, DECOY_AAD_BYTES)
    }

    fun verifyPinWithResult(pin: String): PinVerifyResult {
        if (!isValidPinFormat(pin)) return PinVerifyResult.INVALID
        if (verifyStoredRecord(pin, KEY_PIN_RECORD, AAD_BYTES)) return PinVerifyResult.MAIN
        if (verifyStoredRecord(pin, KEY_DECOY_PIN_RECORD, DECOY_AAD_BYTES)) return PinVerifyResult.DECOY
        return PinVerifyResult.INVALID
    }

    fun verifyPin(pin: String): Boolean = verifyPinWithResult(pin) == PinVerifyResult.MAIN

    fun clearPin() {
        synchronized(lock) {
            storage.remove(KEY_PIN_RECORD)
            storage.remove(KEY_DECOY_PIN_RECORD)
        }
        clearAttempts()
    }

    fun clearDecoyPin() {
        synchronized(lock) {
            storage.remove(KEY_DECOY_PIN_RECORD)
        }
    }

    private fun writePinRecord(
        pin: String,
        nowMs: Long,
        storageKey: String,
        aad: ByteArray,
    ) {
        val salt = ByteArray(PinKdf.SALT_BYTES).also(random::nextBytes)
        val digest = PinKdf.derive(pin, salt, currentKdfVersion, currentIterations)
        try {
            val record = PinRecord(
                saltBase64 = Base64Codec.encode(salt),
                hashBase64 = Base64Codec.encode(digest),
                updatedAt = nowMs,
                kdfVersion = currentKdfVersion,
                iterations = currentIterations,
            )
            val plain = json.encodeToString(record).toByteArray(Charsets.UTF_8)
            try {
                val sealed = cipher.encrypt(plain, aad)
                synchronized(lock) {
                    storage.putString(storageKey, Base64Codec.encode(sealed))
                }
            } finally {
                plain.fill(0)
            }
        } finally {
            salt.fill(0)
            digest.fill(0)
        }
    }

    private fun verifyStoredRecord(
        pin: String,
        storageKey: String,
        aad: ByteArray,
    ): Boolean {
        val encoded = synchronized(lock) { storage.getString(storageKey) } ?: return false
        return runCatching {
            val sealed = Base64Codec.decode(encoded)
            val plain = cipher.decrypt(sealed, aad)
            val record = try {
                json.decodeFromString<PinRecord>(String(plain, Charsets.UTF_8))
            } finally {
                plain.fill(0)
            }
            val salt = Base64Codec.decode(record.saltBase64)
            val expected = Base64Codec.decode(record.hashBase64)
            val actual = PinKdf.derive(pin, salt, record.kdfVersion, record.iterations)
            val matches = try {
                MessageDigest.isEqual(expected, actual)
            } finally {
                salt.fill(0)
                expected.fill(0)
                actual.fill(0)
            }
            if (matches) upgradeKdfIfNeeded(pin, storageKey, aad, record)
            matches
        }.getOrDefault(false)
    }

    /**
     * Lazily re-derives a verified legacy record with the current KDF + a fresh salt. The write
     * replaces the record only after the new digest is ready; any failure is logged and leaves the
     * still-valid legacy record untouched, so migration can never lock the user out. `updatedAt`
     * is preserved: upgrading the verifier is not a PIN change.
     */
    private fun upgradeKdfIfNeeded(
        pin: String,
        storageKey: String,
        aad: ByteArray,
        record: PinRecord,
    ) {
        if (record.kdfVersion >= currentKdfVersion && record.iterations >= currentIterations) return
        runCatching { writePinRecord(pin, record.updatedAt, storageKey, aad) }
            .onFailure { RavenLog.w(TAG, "PIN KDF upgrade failed; legacy verifier retained", it) }
    }

    /** Reads the persisted failure state; see [PinAttemptTracker] for the monotonic-clock rules. */
    fun attemptState(nowMs: Long = System.currentTimeMillis()): PinAttemptState = attempts.attemptState(nowMs)

    fun registerFailedAttempt(
        nowMs: Long = System.currentTimeMillis(),
        maxAttempts: Int,
        lockoutDurationMs: Long,
    ): PinAttemptState = attempts.registerFailedAttempt(nowMs, maxAttempts, lockoutDurationMs)

    fun clearAttempts() = attempts.clearAttempts()

    companion object {
        const val DEFAULT_PREFS_NAME: String = "raven_privacy_lock_v1"
        const val PRIVATE_SPACE_PREFS_NAME: String = "raven_private_space_pin_v1"
        private const val TAG = "PrivacyLockStore"
        internal const val KEY_PIN_RECORD: String = "privacy_pin:v1"
        private const val KEY_DECOY_PIN_RECORD: String = "privacy_decoy_pin:v1"
        internal val AAD_BYTES: ByteArray = "raven-privacy-lock:v1".toByteArray(Charsets.UTF_8)
        private val DECOY_AAD_BYTES: ByteArray = "raven-privacy-decoy-lock:v1".toByteArray(Charsets.UTF_8)

        private val defaultJvmElapsedRealtimeMs: () -> Long = {
            System.nanoTime() / 1_000_000L
        }

        fun isValidPinFormat(pin: String): Boolean =
            pin.length in 4..8 && pin.all { it.isDigit() }
    }
}
