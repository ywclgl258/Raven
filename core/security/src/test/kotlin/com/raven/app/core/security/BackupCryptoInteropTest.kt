package com.raven.app.core.security

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.PasswordConverter
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cross-implementation checks between the old BouncyCastle/JCE backup crypto and the
 * Rust `raven-core::security` ops 760..=762.
 */
class BackupCryptoInteropTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val random = SecureRandom()
    private val registry = SiteRegistry(emptyList())
    private val codec = BackupCodec(validator = BackupValidator(registry), siteRegistry = registry)

    private fun payload(): RavenBackupPayload = RavenBackupPayload(
        exportedAt = 1_730_000_000_000L,
        appVersion = "1.0.0",
    )

    private fun bcArgon2Key(password: CharArray, salt: ByteArray): ByteArray {
        val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(32 * 1024)
            .withIterations(3)
            .withParallelism(1)
            .build()
        val passwordBytes = PasswordConverter.UTF8.convert(password)
        return try {
            val generator = Argon2BytesGenerator().apply { init(parameters) }
            ByteArray(32).also { generator.generateBytes(passwordBytes, it) }
        } finally {
            passwordBytes.fill(0)
        }
    }

    private fun pbkdf2Sha1Key(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance(BackupCodec.KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun jceEncrypt(
        magic: ByteArray,
        salt: ByteArray,
        iv: ByteArray,
        key: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        val header = ByteArray(BackupCodec.HEADER_BYTES)
        System.arraycopy(magic, 0, header, 0, BackupCodec.MAGIC_BYTES)
        System.arraycopy(salt, 0, header, BackupCodec.MAGIC_BYTES, BackupCodec.SALT_BYTES)
        System.arraycopy(iv, 0, header, BackupCodec.MAGIC_BYTES + BackupCodec.SALT_BYTES, BackupCodec.IV_BYTES)
        val cipher = Cipher.getInstance(BackupCodec.CIPHER_TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(BackupCodec.GCM_TAG_BITS, iv),
        )
        cipher.updateAAD(header)
        return header + cipher.doFinal(plaintext)
    }

    private fun jceDecrypt(wire: ByteArray, key: ByteArray): ByteArray {
        val header = wire.copyOfRange(0, BackupCodec.HEADER_BYTES)
        val iv = wire.copyOfRange(
            BackupCodec.MAGIC_BYTES + BackupCodec.SALT_BYTES,
            BackupCodec.HEADER_BYTES,
        )
        val cipher = Cipher.getInstance(BackupCodec.CIPHER_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(BackupCodec.GCM_TAG_BITS, iv),
        )
        cipher.updateAAD(header)
        return cipher.doFinal(wire, BackupCodec.HEADER_BYTES, wire.size - BackupCodec.HEADER_BYTES)
    }

    @Before
    fun requireRustCore() {
        assumeTrue(RustParsers.load())
    }

    @Test
    fun `rvnbk02 bouncycastle and rust decrypt each other`() {
        val original = payload()
        val plaintext = json.encodeToString(original).toByteArray(Charsets.UTF_8)
        val password = "渡鸦备份口令-2026!".toCharArray()
        val salt = ByteArray(BackupCodec.SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(BackupCodec.IV_BYTES).also(random::nextBytes)

        val key = bcArgon2Key(password, salt)
        val bcWire = try {
            jceEncrypt(BackupCodec.RAVEN_V2_MAGIC_BYTES, salt, iv, key, plaintext)
        } finally {
            key.fill(0)
        }
        val decoded = codec.decode(bcWire, password)
        assertEquals(BackupFormat.RAVEN_V2, decoded.format)
        assertEquals(original, decoded.payload)

        val rustWire = codec.encode(original, password)
        val rustSalt = rustWire.copyOfRange(
            BackupCodec.MAGIC_BYTES,
            BackupCodec.MAGIC_BYTES + BackupCodec.SALT_BYTES,
        )
        val rustKey = bcArgon2Key(password, rustSalt)
        val decrypted = try {
            jceDecrypt(rustWire, rustKey)
        } finally {
            rustKey.fill(0)
        }
        assertArrayEquals(plaintext, decrypted)
        assertEquals(original, json.decodeFromString<RavenBackupPayload>(String(decrypted, Charsets.UTF_8)))
    }

    @Test
    fun `rvnbk01 jce and rust decrypt each other`() {
        val original = payload()
        val plaintext = json.encodeToString(original).toByteArray(Charsets.UTF_8)
        val password = "old-pass".toCharArray()
        val salt = ByteArray(BackupCodec.SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(BackupCodec.IV_BYTES).also(random::nextBytes)

        val key = pbkdf2Sha1Key(password, salt, BackupCodec.PBKDF2_ITERATIONS)
        val jceWire = try {
            jceEncrypt(BackupCodec.RAVEN_MAGIC_BYTES, salt, iv, key, plaintext)
        } finally {
            key.fill(0)
        }
        val decoded = codec.decode(jceWire, password)
        assertEquals(BackupFormat.RAVEN_V1, decoded.format)
        assertEquals(original, decoded.payload)

        val rustWire = codec.encryptWireBytes(BackupCodec.RAVEN_MAGIC_BYTES, plaintext.copyOf(), password)
        val rustSalt = rustWire.copyOfRange(
            BackupCodec.MAGIC_BYTES,
            BackupCodec.MAGIC_BYTES + BackupCodec.SALT_BYTES,
        )
        val rustKey = pbkdf2Sha1Key(password, rustSalt, BackupCodec.PBKDF2_ITERATIONS)
        val decrypted = try {
            jceDecrypt(rustWire, rustKey)
        } finally {
            rustKey.fill(0)
        }
        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun `pin kdf matches jce and bouncycastle`() {
        val pin = "2580"
        val salt = ByteArray(PinKdf.SALT_BYTES) { (it + 1).toByte() }
        val iterations = 1_000

        val legacy = PinKdf.derive(pin, salt, PinKdf.LEGACY_VERSION, iterations)
        val legacySpec = PBEKeySpec(pin.toCharArray(), salt, iterations, PinKdf.HASH_BITS)
        val expectedLegacy = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(legacySpec).encoded
        } finally {
            legacySpec.clearPassword()
        }
        assertArrayEquals(expectedLegacy, legacy)

        val current = PinKdf.derive(pin, salt, PinKdf.CURRENT_VERSION, iterations)
        val currentSpec = PBEKeySpec(pin.toCharArray(), salt, iterations, PinKdf.HASH_BITS)
        val expectedCurrent = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256", BouncyCastleProvider())
                .generateSecret(currentSpec)
                .encoded
        } finally {
            currentSpec.clearPassword()
        }
        assertArrayEquals(expectedCurrent, current)
    }
}
