package com.raven.app.core.security

import com.raven.app.core.common.RustParsers
import java.nio.CharBuffer
import kotlinx.serialization.Serializable

/**
 * Versioned PIN KDF records. Version 1 is the original PBKDF2/SHA-1 100k verifier; version 2 uses
 * PBKDF2-HMAC-SHA256 with a higher iteration count. Legacy records decode unchanged because both
 * `kdfVersion` and `iterations` carry defaults, and a successful verification lazily upgrades them.
 */
@Serializable
internal data class PinRecord(
    val saltBase64: String,
    val hashBase64: String,
    val updatedAt: Long,
    val kdfVersion: Int = PinKdf.LEGACY_VERSION,
    val iterations: Int = PinKdf.LEGACY_ITERATIONS,
)

/** Persisted PIN failure state so force-stopping the process cannot reset the lockout. */
@Serializable
internal data class AttemptRecord(
    val failedAttempts: Int,
    val lockoutUntilEpochMs: Long = 0L,
    val lockoutUntilElapsedMs: Long = 0L,
    val recordedElapsedMs: Long = 0L,
)

/** Salted PBKDF2 derivation with explicit version/iteration parameters (never stores the PIN). */
internal object PinKdf {
    const val LEGACY_VERSION: Int = 1
    const val CURRENT_VERSION: Int = 2
    const val LEGACY_ITERATIONS: Int = 100_000

    /** OWASP 2023 recommendation for PBKDF2-HMAC-SHA256. */
    const val CURRENT_ITERATIONS: Int = 310_000
    const val SALT_BYTES: Int = 16
    const val HASH_BITS: Int = 256

    fun derive(pin: String, salt: ByteArray, version: Int, iterations: Int): ByteArray {
        val passwordBytes = pin.encodeToByteArray()
        return try {
            val derived = RustParsers.request(760, {
                int(version)
                int(iterations)
                int(HASH_BITS / Byte.SIZE_BITS)
                bytes(passwordBytes)
                bytes(salt)
            }) { bytes() }
            if (derived == null) throw IllegalStateException("Rust PIN KDF (op 760) unavailable")
            derived
        } finally {
            passwordBytes.fill(0)
        }
    }
}

/** UTF-8 password bytes without creating an immutable String copy of the secret. */
internal fun CharArray.encodeUtf8(): ByteArray {
    val encoded = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(this))
    return ByteArray(encoded.remaining()).also(encoded::get)
}
