package com.raven.app.core.security

import android.content.Context
import android.os.SystemClock
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Persisted PIN failure state so force-stopping the process cannot reset the lockout. */
data class PinAttemptState(
    val failedAttempts: Int = 0,
    val lockoutUntilEpochMs: Long = 0L,
    val remainingLockoutMs: Long = 0L,
)

/** Outcome of verifying a candidate PIN against main and optional decoy/guest PINs. */
enum class PinVerifyResult {
    MAIN,
    DECOY,
    INVALID,
}

/**
 * Encrypted local PIN lock credential store backed by [VaultCipher] (AndroidKeyStore AES-256-GCM).
 *
 * Stores salted PBKDF2-HMAC-SHA1 digests only — never plaintext PINs and never included in backups
 * or [SessionVault.clearAll]. Supports an optional secondary decoy/guest PIN stored under an
 * independent key and AAD (also strictly excluded from backups).
 */
class PrivacyLockStore(
    private val cipher: VaultCipher,
    private val storage: VaultStorage,
    private val random: SecureRandom = SecureRandom(),
    private val elapsedRealtimeMs: () -> Long = defaultJvmElapsedRealtimeMs,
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

    @Serializable
    private data class PinRecord(
        val saltBase64: String,
        val hashBase64: String,
        val updatedAt: Long,
    )

    @Serializable
    private data class AttemptRecord(
        val failedAttempts: Int,
        val lockoutUntilEpochMs: Long = 0L,
        val lockoutUntilElapsedMs: Long = 0L,
        val recordedElapsedMs: Long = 0L,
    )

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }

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
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val digest = deriveHash(pin, salt)
        try {
            val record = PinRecord(
                saltBase64 = Base64Codec.encode(salt),
                hashBase64 = Base64Codec.encode(digest),
                updatedAt = nowMs,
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

    private fun verifyStoredRecord(pin: String, storageKey: String, aad: ByteArray): Boolean {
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
            val actual = deriveHash(pin, salt)
            try {
                MessageDigest.isEqual(expected, actual)
            } finally {
                salt.fill(0)
                expected.fill(0)
                actual.fill(0)
            }
        }.getOrDefault(false)
    }

    /**
     * Reads the persisted failure state using the monotonic clock ([elapsedRealtimeMs]) so rolling
     * system wall-clock time forward or backward cannot bypass an active cooldown. A device reboot
     * resets [elapsedRealtimeMs] below `recordedElapsedMs`, safely clearing stale lockouts.
     */
    fun attemptState(nowMs: Long = System.currentTimeMillis()): PinAttemptState {
        val encoded = synchronized(lock) { storage.getString(KEY_ATTEMPT_RECORD) } ?: return PinAttemptState()
        val record = runCatching {
            val sealed = Base64Codec.decode(encoded)
            val plain = cipher.decrypt(sealed, ATTEMPT_AAD_BYTES)
            try {
                json.decodeFromString<AttemptRecord>(String(plain, Charsets.UTF_8))
            } finally {
                plain.fill(0)
            }
        }.getOrElse {
            clearAttempts()
            return PinAttemptState()
        }
        val nowElapsed = elapsedRealtimeMs().coerceAtLeast(0L)
        if (record.lockoutUntilElapsedMs > 0L) {
            // Device reboot detected (monotonic clock restarted below recorded point): reset safely.
            if (record.recordedElapsedMs > 0L && nowElapsed < record.recordedElapsedMs) {
                clearAttempts()
                return PinAttemptState()
            }
            val remainingMs = record.lockoutUntilElapsedMs - nowElapsed
            if (remainingMs <= 0L) {
                clearAttempts()
                return PinAttemptState()
            }
            return PinAttemptState(
                failedAttempts = record.failedAttempts.coerceAtLeast(0),
                lockoutUntilEpochMs = nowMs + remainingMs,
                remainingLockoutMs = remainingMs,
            )
        }
        // Legacy wall-clock record fallback (upgrades from pre-monotonic builds)
        if (record.lockoutUntilEpochMs in 1..nowMs) {
            clearAttempts()
            return PinAttemptState()
        }
        val legacyRemaining = if (record.lockoutUntilEpochMs > nowMs) {
            record.lockoutUntilEpochMs - nowMs
        } else {
            0L
        }
        return PinAttemptState(
            failedAttempts = record.failedAttempts.coerceAtLeast(0),
            lockoutUntilEpochMs = record.lockoutUntilEpochMs.coerceAtLeast(0L),
            remainingLockoutMs = legacyRemaining,
        )
    }

    fun registerFailedAttempt(
        nowMs: Long = System.currentTimeMillis(),
        maxAttempts: Int,
        lockoutDurationMs: Long,
    ): PinAttemptState = synchronized(lock) {
        val current = attemptState(nowMs)
        val nowElapsed = elapsedRealtimeMs().coerceAtLeast(0L)
        val nextAttempts = current.failedAttempts + 1
        val duration = lockoutDurationMs.coerceAtLeast(0L)
        val locked = nextAttempts >= maxAttempts && duration > 0L
        val lockoutUntilEpoch = if (locked) nowMs + duration else 0L
        val lockoutUntilElapsed = if (locked) nowElapsed + duration else 0L
        val record = AttemptRecord(
            failedAttempts = nextAttempts,
            lockoutUntilEpochMs = lockoutUntilEpoch,
            lockoutUntilElapsedMs = lockoutUntilElapsed,
            recordedElapsedMs = nowElapsed,
        )
        val plain = json.encodeToString(AttemptRecord.serializer(), record).toByteArray(Charsets.UTF_8)
        try {
            val sealed = cipher.encrypt(plain, ATTEMPT_AAD_BYTES)
            storage.putString(KEY_ATTEMPT_RECORD, Base64Codec.encode(sealed))
        } finally {
            plain.fill(0)
        }
        PinAttemptState(
            failedAttempts = nextAttempts,
            lockoutUntilEpochMs = lockoutUntilEpoch,
            remainingLockoutMs = if (locked) duration else 0L,
        )
    }

    fun clearAttempts() {
        synchronized(lock) {
            storage.remove(KEY_ATTEMPT_RECORD)
        }
    }

    private fun deriveHash(pin: String, salt: ByteArray): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, PBKDF2_ITERATIONS, HASH_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            chars.fill('\u0000')
            spec.clearPassword()
        }
    }

    companion object {
        const val DEFAULT_PREFS_NAME: String = "raven_privacy_lock_v1"
        const val PRIVATE_SPACE_PREFS_NAME: String = "raven_private_space_pin_v1"
        private const val KEY_PIN_RECORD: String = "privacy_pin:v1"
        private const val KEY_DECOY_PIN_RECORD: String = "privacy_decoy_pin:v1"
        private val AAD_BYTES: ByteArray = "raven-privacy-lock:v1".toByteArray(Charsets.UTF_8)
        private val DECOY_AAD_BYTES: ByteArray = "raven-privacy-decoy-lock:v1".toByteArray(Charsets.UTF_8)
        private const val KEY_ATTEMPT_RECORD: String = "privacy_attempts:v1"
        private val ATTEMPT_AAD_BYTES: ByteArray = "raven-privacy-lock-attempts:v1".toByteArray(Charsets.UTF_8)
        private const val KDF_ALGORITHM: String = "PBKDF2WithHmacSHA1"
        private const val PBKDF2_ITERATIONS: Int = 100_000
        private const val SALT_BYTES: Int = 16
        private const val HASH_BITS: Int = 256

        private val defaultJvmElapsedRealtimeMs: () -> Long = {
            System.nanoTime() / 1_000_000L
        }

        fun isValidPinFormat(pin: String): Boolean =
            pin.length in 4..8 && pin.all { it.isDigit() }
    }
}
