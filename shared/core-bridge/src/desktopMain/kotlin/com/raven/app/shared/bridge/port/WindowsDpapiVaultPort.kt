package com.raven.app.shared.bridge.port

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Windows DPAPI-backed [OsVaultPort].
 *
 * Generates a random 256-bit AES master key protected via `CryptProtectData` with
 * `CRYPTPROTECT_UI_FORBIDDEN` and fixed domain entropy, stored atomically at [keyFile].
 * Encrypts/decrypts payloads using AES-256-GCM in the exact v1 wire format:
 * `iv[12] || aesGcmCiphertext || gcmTag[16]`.
 *
 * Zero plaintext fallback: any DPAPI or GCM failure throws [SecurityException].
 */
class WindowsDpapiVaultPort(
    private val keyFile: Path,
) : OsVaultPort {
    private val keyLock = Any()
    private val random = SecureRandom()

    @Volatile
    private var cachedMasterKey: ByteArray? = null

    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        val key = getOrCreateMasterKey()
        try {
            val iv = ByteArray(IV_LENGTH_BYTES).also(random::nextBytes)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LENGTH_BITS, iv))
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            val encrypted = cipher.doFinal(plaintext)
            return iv + encrypted
        } catch (e: GeneralSecurityException) {
            throw SecurityException("Windows DPAPI AES-256-GCM encryption failed", e)
        }
    }

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray {
        if (ciphertext.size < MIN_CIPHERTEXT_BYTES) {
            throw SecurityException("Vault ciphertext is truncated or malformed")
        }
        val key = getOrCreateMasterKey()
        try {
            val iv = ciphertext.copyOfRange(0, IV_LENGTH_BYTES)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LENGTH_BITS, iv))
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            return cipher.doFinal(ciphertext, IV_LENGTH_BYTES, ciphertext.size - IV_LENGTH_BYTES)
        } catch (e: GeneralSecurityException) {
            throw SecurityException("Vault authentication failed (tampered or key mismatch)", e)
        }
    }

    private fun getOrCreateMasterKey(): ByteArray = synchronized(keyLock) {
        cachedMasterKey?.let { return it }
        val loaded = if (Files.isRegularFile(keyFile)) {
            unprotectWithDpapi(Files.readAllBytes(keyFile))
        } else {
            val fresh = ByteArray(KEY_LENGTH_BYTES).also(random::nextBytes)
            val sealed = protectWithDpapi(fresh)
            writeAtomically(keyFile, sealed)
            fresh
        }
        if (loaded.size != KEY_LENGTH_BYTES) {
            throw SecurityException("Unprotected DPAPI master key has invalid length: ${loaded.size}")
        }
        cachedMasterKey = loaded
        loaded
    }

    private fun protectWithDpapi(plaintext: ByteArray): ByteArray {
        val dataIn = DataBlob.fromBytes(plaintext)
        val entropy = DataBlob.fromBytes(DPAPI_ENTROPY)
        val dataOut = DataBlob()
        val ok = Crypt32.INSTANCE.CryptProtectData(
            dataIn,
            "Raven Vault Master Key",
            entropy,
            null,
            null,
            CRYPTPROTECT_UI_FORBIDDEN,
            dataOut,
        )
        if (!ok) {
            throw SecurityException("CryptProtectData failed with Win32 error ${Native.getLastError()}")
        }
        return dataOut.takeAndFree()
    }

    private fun unprotectWithDpapi(ciphertext: ByteArray): ByteArray {
        val dataIn = DataBlob.fromBytes(ciphertext)
        val entropy = DataBlob.fromBytes(DPAPI_ENTROPY)
        val dataOut = DataBlob()
        val ok = Crypt32.INSTANCE.CryptUnprotectData(
            dataIn,
            null,
            entropy,
            null,
            null,
            CRYPTPROTECT_UI_FORBIDDEN,
            dataOut,
        )
        if (!ok) {
            throw SecurityException("CryptUnprotectData failed with Win32 error ${Native.getLastError()}")
        }
        return dataOut.takeAndFree()
    }

    private fun writeAtomically(target: Path, bytes: ByteArray) {
        target.parent?.let { Files.createDirectories(it) }
        val tmp = target.resolveSibling("${target.fileName}.tmp")
        Files.write(tmp, bytes)
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Structure.FieldOrder("cbData", "pbData")
    class DataBlob : Structure() {
        @JvmField var cbData: Int = 0
        @JvmField var pbData: Pointer? = null

        fun takeAndFree(): ByteArray {
            val ptr = pbData ?: throw SecurityException("DPAPI returned null output buffer")
            return try {
                if (cbData < 0) {
                    throw SecurityException("DPAPI returned invalid buffer length: $cbData")
                }
                ptr.getByteArray(0, cbData)
            } finally {
                Kernel32.INSTANCE.LocalFree(ptr)
                pbData = null
                cbData = 0
            }
        }

        companion object {
            fun fromBytes(bytes: ByteArray): DataBlob = DataBlob().apply {
                if (bytes.isNotEmpty()) {
                    val mem = Memory(bytes.size.toLong())
                    mem.write(0, bytes, 0, bytes.size)
                    cbData = bytes.size
                    pbData = mem
                }
            }
        }
    }

    private interface Crypt32 : Library {
        fun CryptProtectData(
            pDataIn: DataBlob,
            szDataDescr: String?,
            pOptionalEntropy: DataBlob?,
            pvReserved: Pointer?,
            pPromptStruct: Pointer?,
            dwFlags: Int,
            pDataOut: DataBlob,
        ): Boolean

        fun CryptUnprotectData(
            pDataIn: DataBlob,
            ppszDataDescr: Pointer?,
            pOptionalEntropy: DataBlob?,
            pvReserved: Pointer?,
            pPromptStruct: Pointer?,
            dwFlags: Int,
            pDataOut: DataBlob,
        ): Boolean

        companion object {
            val INSTANCE: Crypt32 = Native.load("Crypt32", Crypt32::class.java)
        }
    }

    private interface Kernel32 : Library {
        fun LocalFree(hMem: Pointer?): Pointer?

        companion object {
            val INSTANCE: Kernel32 = Native.load("Kernel32", Kernel32::class.java)
        }
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_LENGTH_BYTES = 32
        private const val IV_LENGTH_BYTES = 12
        private const val TAG_LENGTH_BITS = 128
        private const val TAG_LENGTH_BYTES = TAG_LENGTH_BITS / 8
        private const val MIN_CIPHERTEXT_BYTES = IV_LENGTH_BYTES + TAG_LENGTH_BYTES
        private const val CRYPTPROTECT_UI_FORBIDDEN = 0x1
        private val DPAPI_ENTROPY = "raven-v2-dpapi-master-v1".encodeToByteArray()
    }
}
