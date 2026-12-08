package com.raven.app.core.security

import kotlinx.serialization.json.Json

/** Persisted PIN failure state exposed to the lock screen. */
data class PinAttemptState(
    val failedAttempts: Int = 0,
    val lockoutUntilEpochMs: Long = 0L,
    val remainingLockoutMs: Long = 0L,
)

/**
 * Encrypted PIN failure/lockout tracker.
 *
 * Uses the monotonic clock ([elapsedRealtimeMs]) so rolling the wall clock forward or backward
 * cannot bypass an active cooldown; a reboot resets [elapsedRealtimeMs] below `recordedElapsedMs`
 * and safely clears stale lockouts. The state is sealed with the same vault cipher as the PIN
 * record, so force-stopping the process cannot reset the attempt counter.
 */
internal class PinAttemptTracker(
    private val cipher: VaultCipher,
    private val storage: VaultStorage,
    private val elapsedRealtimeMs: () -> Long,
) {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }

    fun attemptState(nowMs: Long = System.currentTimeMillis()): PinAttemptState {
        val encoded = synchronized(lock) { storage.getString(KEY_ATTEMPT_RECORD) } ?: return PinAttemptState()
        val record = runCatching {
            val plain = cipher.decrypt(Base64Codec.decode(encoded), ATTEMPT_AAD_BYTES)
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
            // Device reboot detected (monotonic clock restarted below the recorded point): reset safely.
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

    private companion object {
        const val KEY_ATTEMPT_RECORD: String = "privacy_attempts:v1"
        val ATTEMPT_AAD_BYTES: ByteArray = "raven-privacy-lock-attempts:v1".toByteArray(Charsets.UTF_8)
    }
}
