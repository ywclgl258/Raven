package com.raven.app.core.security

import com.raven.app.core.common.NativeBackupPreview
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.security.SecureRandom

enum class BackupFormat {
    RAVEN_V2,
    RAVEN_V1,
    LEGACY_R34V_V1,
}

data class DecodedBackup(
    val format: BackupFormat,
    val payload: RavenBackupPayload,
    val summary: BackupSummary,
)

/** Native imports keep the original bytes off the JVM between preview and confirmation. */
class PreparedBackup internal constructor(
    val format: BackupFormat,
    val summary: BackupSummary,
    val source: NativeBackupPreview?,
    private val original: RavenBackupPayload?,
) : Closeable {
    /** Only the Room adapter and explicit whole-payload callers need this view. */
    val payload: RavenBackupPayload get() = original ?: checkNotNull(source).materialize()
    override fun close() { source?.close() }
}

/**
 * Thrown when encrypted backup encoding or decoding fails (weak password, invalid magic,
 * wrong password, tampered header/ciphertext, or oversized payload).
 */
class BackupCodecException(
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)

/**
 * Raven exports use RVNBK02 with Argon2id and AES-256-GCM. RVNBK01 and R34VBK01 imports
 * retain PBKDF2-HMAC-SHA1. The authenticated 36-byte header contains the magic, salt and IV.
 * Op 776 shares the authenticated opener with raw interop op 762, then checks
 * collection bounds and maps legacy sites and personal records into one Raven payload.
 */
class BackupCodec(
    private val validator: BackupValidator,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val random: SecureRandom = SecureRandom(),
    internal val pbkdf2Iterations: Int = PBKDF2_ITERATIONS,
) {
    constructor(
        validator: BackupValidator,
        siteRegistry: SiteRegistry,
    ) : this(
        validator = validator,
        siteRegistryProvider = { siteRegistry },
    )

    private val nativeJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Inspects the 8-byte file magic without decrypting. Returns `null` for unrecognized formats.
     */
    fun detectFormat(bytes: ByteArray): BackupFormat? {
        if (bytes.size < MAGIC_BYTES) return null
        val prefix = bytes.copyOfRange(0, MAGIC_BYTES)
        return when {
            prefix.contentEquals(RAVEN_V2_MAGIC_BYTES) -> BackupFormat.RAVEN_V2
            prefix.contentEquals(RAVEN_MAGIC_BYTES) -> BackupFormat.RAVEN_V1
            prefix.contentEquals(LEGACY_R34V_MAGIC_BYTES) -> BackupFormat.LEGACY_R34V_V1
            else -> null
        }
    }

    /** Validates and encrypts [payload] into the native Raven RVNBK02 wire format. */
    fun encode(
        payload: RavenBackupPayload,
        password: CharArray,
        registryOverride: SiteRegistry? = null,
    ): ByteArray {
        if (password.size < MIN_PASSWORD_LENGTH) {
            throw BackupCodecException("备份密码至少需要 $MIN_PASSWORD_LENGTH 个字符")
        }
        validator.validate(payload, registryOverride)
        val plain = nativeJson.encodeToString(payload).toByteArray(Charsets.UTF_8)
        if (plain.size > RavenBackupPayload.MAX_PLAINTEXT_BYTES) {
            plain.fill(0)
            throw BackupCodecException("备份数据超过 16 MiB 上限")
        }
        return encryptWireBytes(RAVEN_V2_MAGIC_BYTES, plain, password)
    }

    private fun checkedFormat(bytes: ByteArray, password: CharArray): BackupFormat {
        val minSize = HEADER_BYTES + GCM_TAG_BYTES
        val maxSize = RavenBackupPayload.MAX_PLAINTEXT_BYTES + HEADER_BYTES + GCM_TAG_BYTES
        if (bytes.size !in minSize..maxSize) {
            throw BackupCodecException("不是受支持的 Raven / R34V 备份文件")
        }
        val detected = detectFormat(bytes) ?: throw BackupCodecException("不是受支持的 Raven / R34V 备份文件")
        if (password.isEmpty()) {
            throw BackupCodecException("请输入备份密码")
        }
        return detected
    }

    private fun RustParsers.Packet.writeImport(
        detected: BackupFormat,
        registry: SiteRegistry,
        wire: ByteArray,
        password: ByteArray,
    ) {
        strings(BackupValidator.ALLOWED_SETTINGS_KEYS)
        if (detected == BackupFormat.LEGACY_R34V_V1) legacyCatalog(registry) else int(0)
        bytes(wire)
        int(pbkdf2Iterations)
        bytes(password)
    }

    /** Authenticate once, validate across bounded pages and leave the actual merge for confirmation. */
    suspend fun prepareImport(
        bytes: ByteArray,
        password: CharArray,
        native: Boolean,
        onMetadata: (RavenBackupPayload) -> Unit = {},
        onPage: (String, RavenBackupPayload) -> Unit = { _, _ -> },
    ): PreparedBackup {
        if (!native) {
            val decoded = decode(bytes, password)
            return PreparedBackup(decoded.format, decoded.summary, null, decoded.payload)
        }
        val detected = checkedFormat(bytes, password)
        val registry = siteRegistryProvider()
        val context = currentCoroutineContext()
        context.ensureActive()
        val secret = password.encodeUtf8()
        try {
            val (source, summary) = NativeBackupPreview.open(
                write = { writeImport(detected, registry, bytes, secret) },
                onError = { code ->
                    if (code == ERR_INVALID) throw BackupValidationException("备份结构、设置或记录数量无效")
                    if (code == ERR_BUSY) throw BackupCodecException("备份预览占用空间过多，请先关闭其他预览")
                    throw decryptFailure(code)
                },
            ) { format, metadata, pages ->
                context.ensureActive()
                require(formatOf(format) == detected)
                onMetadata(metadata)
                validator.validatePages(metadata, registry, pages) { name, page ->
                    context.ensureActive()
                    onPage(name, page)
                }.also { context.ensureActive() }
            }
            return PreparedBackup(detected, summary, source, null)
        } catch (error: BackupCodecException) {
            throw error
        } catch (_: IllegalArgumentException) {
            // A serializer or host-policy diagnostic can contain private data.
            throw BackupValidationException("备份站点、设置或记录无效")
        } finally {
            secret.fill(0)
        }
    }

    /** Compatibility API for callers that require the complete object graph. */
    @OptIn(ExperimentalSerializationApi::class)
    fun decode(
        bytes: ByteArray,
        password: CharArray,
        registryOverride: SiteRegistry? = null,
    ): DecodedBackup {
        val detected = checkedFormat(bytes, password)
        val registry = registryOverride ?: siteRegistryProvider()
        val passwordBytes = password.encodeUtf8()
        val result = try {
            RustParsers.cryptoRequest(776, {
                writeImport(detected, registry, bytes, passwordBytes)
            }) {
                if (flag()) {
                    val format = int()
                    val plain = sensitiveStream(RavenBackupPayload.MAX_PLAINTEXT_BYTES)
                    // A zero-length personal field marks a fully mapped R34V payload.
                    // Only a legacy file that expanded beyond the frame limit has no marker.
                    val rawLegacy = format == FORMAT_ID_LEGACY_R34V && !hasRemaining()
                    if (hasRemaining()) require(format == FORMAT_ID_LEGACY_R34V && int() == 0)
                    NativeDecryptResult(format, plain, rawLegacy, 0)
                } else {
                    NativeDecryptResult(-1, null, false, int())
                }
            }
        } finally {
            passwordBytes.fill(0)
        }
        if (result == null) throw BackupCodecException("密码不正确或备份文件已损坏")
        if (result.errorCode == ERR_INVALID) throw BackupValidationException("备份结构、设置或记录数量无效")
        if (result.plaintext == null) throw decryptFailure(result.errorCode)
        val payload = result.plaintext.use { plain ->
            if (formatOf(result.formatId) != detected) throw BackupCodecException("备份格式不匹配")
            try {
                if (result.rawLegacy) {
                    LegacyR34vBackupAdapter.decodeToRavenPayload(plain, registry)
                } else {
                    nativeJson.decodeFromStream(RavenBackupPayload.serializer(), plain)
                }
            } catch (_: BackupValidationException) {
                throw BackupValidationException("旧版备份记录无效")
            } catch (_: IllegalArgumentException) {
                // Serializer diagnostics may contain decrypted text, even in nested causes.
                throw BackupValidationException("备份 JSON 格式无效")
            }
        }
        val summary = try {
            validator.validate(payload, registry)
        } catch (_: IllegalArgumentException) {
            // Validator details can include URLs, setting values and private identifiers.
            throw BackupValidationException("备份站点、设置或记录无效")
        }
        return DecodedBackup(detected, payload, summary)
    }

    private fun RustParsers.Packet.legacyCatalog(registry: SiteRegistry) {
        val sites = registry.catalog.value.identities.keys + SiteId.RETIRED_HOSTS.keys + SiteId.LOCAL + SiteId.GLOBAL
        int(sites.size)
        sites.forEach { id ->
            text(id.value)
            text(registry.get(id)?.descriptor?.baseUrl ?: SiteId.RETIRED_HOSTS[id]?.let { "https://$it" }.orEmpty())
            text(legacyMediaKind(id, null, registry).name)
            text(legacyMediaKind(id, "GALLERY", registry).name)
            text(legacyFavoriteKind("gallery", id, registry).name)
        }
    }

    internal fun encryptWireBytes(magic: ByteArray, plaintext: ByteArray, password: CharArray): ByteArray {
        requireNotNull(detectFormat(magic)) { "Unsupported backup magic" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val passwordBytes = password.encodeUtf8()
        return try {
            val result = RustParsers.cryptoRequest(761, {
                bytes(magic)
                bytes(salt)
                bytes(iv)
                int(pbkdf2Iterations)
                bytes(passwordBytes)
                bytes(plaintext)
            }) {
                val ok = int()
                if (ok == 1) NativeEncryptResult(bytes(), 0) else NativeEncryptResult(null, int())
            }
            if (result == null) throw BackupCodecException("备份加密失败")
            if (result.wire == null) throw encryptFailure(result.errorCode)
            result.wire
        } finally {
            passwordBytes.fill(0)
            plaintext.fill(0)
        }
    }

    private fun formatOf(formatId: Int): BackupFormat = when (formatId) {
        FORMAT_ID_RAVEN_V2 -> BackupFormat.RAVEN_V2
        FORMAT_ID_RAVEN_V1 -> BackupFormat.RAVEN_V1
        FORMAT_ID_LEGACY_R34V -> BackupFormat.LEGACY_R34V_V1
        else -> throw BackupCodecException("不是受支持的 Raven / R34V 备份文件")
    }

    private fun encryptFailure(code: Int): BackupCodecException = when (code) {
        ERR_FORMAT -> BackupCodecException("不是受支持的 Raven / R34V 备份文件")
        ERR_OVERSIZED -> BackupCodecException("备份数据超过 16 MiB 上限")
        else -> BackupCodecException("备份加密失败")
    }

    private fun decryptFailure(code: Int): BackupCodecException = when (code) {
        ERR_FORMAT -> BackupCodecException("不是受支持的 Raven / R34V 备份文件")
        ERR_OVERSIZED -> BackupCodecException("备份明文超过 16 MiB 上限")
        else -> BackupCodecException("密码不正确或备份文件已损坏")
    }

    private class NativeEncryptResult(val wire: ByteArray?, val errorCode: Int)

    private class NativeDecryptResult(
        val formatId: Int,
        val plaintext: ByteArrayInputStream?,
        val rawLegacy: Boolean,
        val errorCode: Int,
    )

    companion object {
        const val MIN_PASSWORD_LENGTH: Int = 12
        const val PBKDF2_ITERATIONS: Int = 600_000
        const val KEY_BITS: Int = 256
        const val MAGIC_BYTES: Int = 8
        const val SALT_BYTES: Int = 16
        const val IV_BYTES: Int = 12
        const val HEADER_BYTES: Int = MAGIC_BYTES + SALT_BYTES + IV_BYTES // 36
        const val GCM_TAG_BITS: Int = 128
        const val GCM_TAG_BYTES: Int = GCM_TAG_BITS / 8

        const val KDF_ALGORITHM: String = "PBKDF2WithHmacSHA1"
        const val CIPHER_TRANSFORMATION: String = "AES/GCM/NoPadding"

        private const val FORMAT_ID_RAVEN_V2: Int = 0
        private const val FORMAT_ID_RAVEN_V1: Int = 1
        private const val FORMAT_ID_LEGACY_R34V: Int = 2
        private const val ERR_FORMAT: Int = 1
        private const val ERR_OVERSIZED: Int = 3
        private const val ERR_INVALID: Int = 4
        private const val ERR_BUSY: Int = 5

        val RAVEN_V2_MAGIC_BYTES: ByteArray = "RVNBK02\u0000".toByteArray(Charsets.US_ASCII)

        /** Exact 8-byte native magic: `"RVNBK01\u0000"` (`52 56 4E 42 4B 30 31 00`). */
        val RAVEN_MAGIC_BYTES: ByteArray = byteArrayOf(
            0x52, 0x56, 0x4E, 0x42, 0x4B, 0x30, 0x31, 0x00,
        )

        /** Exact 8-byte legacy R34V magic: `"R34VBK01"` (`52 33 34 56 42 4B 30 31`). */
        val LEGACY_R34V_MAGIC_BYTES: ByteArray = byteArrayOf(
            0x52, 0x33, 0x34, 0x56, 0x42, 0x4B, 0x30, 0x31,
        )
    }
}
