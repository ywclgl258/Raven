package com.raven.app.core.security

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.serialization.Serializable
import org.bouncycastle.jce.provider.BouncyCastleProvider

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

    private const val LEGACY_ALGORITHM: String = "PBKDF2WithHmacSHA1"
    private const val SHA256_ALGORITHM: String = "PBKDF2WithHmacSHA256"
    private val bcProvider = BouncyCastleProvider()

    fun derive(pin: String, salt: ByteArray, version: Int, iterations: Int): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, HASH_BITS)
        return try {
            factoryFor(version).generateSecret(spec).encoded
        } finally {
            chars.fill('\u0000')
            spec.clearPassword()
        }
    }

    /** The platform lacks PBKDF2-HMAC-SHA256 below API 26; pin the bundled BC provider for v2. */
    private fun factoryFor(version: Int): SecretKeyFactory =
        if (version >= CURRENT_VERSION) {
            SecretKeyFactory.getInstance(SHA256_ALGORITHM, bcProvider)
        } else {
            SecretKeyFactory.getInstance(LEGACY_ALGORITHM)
        }
}
