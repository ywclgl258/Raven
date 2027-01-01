package com.raven.app.core.security

import android.content.Context
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.log.RavenLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 第三方或内置免费听书音源种类。 */
@Serializable
enum class NovelTtsSourceKind(val label: String) {
    EDGE_TTS("Edge 神经语音（免费）"),
    OPENAI_COMPATIBLE("OpenAI 兼容"),
    FISH_AUDIO("Fish Audio"),
    MINIMAX("MiniMax"),
    QWEN("通义千问"),
}

/**
 * 听书音源配置。API Key 以 sealed 形式保存在独立键中，不参与 DataStore 便携备份。
 */
@Serializable
data class NovelTtsSourceConfig(
    val kind: NovelTtsSourceKind = NovelTtsSourceKind.OPENAI_COMPATIBLE,
    val endpointUrl: String = "",
    val sealedApiKey: String = "",
    /** 音色 ID 列表（Edge 神经语音 / OpenAI 兼容 voice 名 / Fish reference_id / MiniMax、Qwen 音色 ID）。 */
    val voiceIds: List<String> = emptyList(),
    val selectedVoiceId: String = "",
) {
    val isConfigured: Boolean
        get() = when (kind) {
            NovelTtsSourceKind.EDGE_TTS -> selectedVoiceId.isNotBlank()
            else -> endpointUrl.startsWith("https://") && sealedApiKey.isNotBlank() && selectedVoiceId.isNotBlank()
        }
}

/**
 * Hardware/KeyStore AES-256-GCM encrypted store for third-party novel TTS API credentials.
 * 与 [WebDavCredentialStore] 同构：永不导出到 RavenBackupPayload。
 */
class NovelTtsSourceStore(
    private val cipher: VaultCipher,
    private val storage: VaultStorage,
) {
    constructor(
        context: Context,
        prefsName: String = DEFAULT_PREFS_NAME,
    ) : this(
        cipher = AndroidKeyStoreVaultCipher(),
        storage = SharedPreferencesVaultStorage(
            context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE),
        ),
    )

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun hasConfig(): Boolean = synchronized(lock) { storage.getString(KEY_CONFIG) != null }

    fun load(): NovelTtsSourceConfig? = synchronized(lock) {
        val encoded = storage.getString(KEY_CONFIG) ?: return@synchronized null
        val plain = runCatching {
            cipher.decrypt(Base64Codec.decode(encoded), AAD_BYTES)
        }.onFailure { RavenLog.w("NovelTtsSourceStore", "Unable to open voice configuration") }.getOrNull() ?: return@synchronized null
        try {
            json.decodeFromString<NovelTtsSourceConfig>(String(plain, Charsets.UTF_8))
        } catch (_: IllegalArgumentException) {
            RavenLog.w("NovelTtsSourceStore", "Invalid voice configuration")
            null
        } finally {
            plain.fill(0)
        }
    }

    /** 保存配置；apiKey 非空则重新加密写入，为空保留已存 Key。返回归一化结果。 */
    fun save(config: NovelTtsSourceConfig, apiKey: String?): NovelTtsSourceConfig {
        val normalized = normalize(config)
        val sealedKey = when {
            normalized.kind == NovelTtsSourceKind.EDGE_TTS -> ""
            !apiKey.isNullOrBlank() -> {
                val key = apiKey.trim()
                require(key.length >= MIN_API_KEY_LENGTH) { "API Key 长度至少需要 $MIN_API_KEY_LENGTH 个字符" }
                sealKey(key)
            }
            else -> normalized.sealedApiKey
        }
        if (normalized.kind != NovelTtsSourceKind.EDGE_TTS) {
            require(normalized.endpointUrl.isNotEmpty() || sealedKey.isBlank()) { "配置了 API Key 时必须填写音源地址" }
        }
        val withKey = normalized.copy(sealedApiKey = sealedKey)
        val plain = json.encodeToString(withKey).toByteArray(Charsets.UTF_8)
        try {
            val sealed = cipher.encrypt(plain, AAD_BYTES)
            synchronized(lock) { storage.putString(KEY_CONFIG, Base64Codec.encode(sealed)) }
        } finally {
            plain.fill(0)
        }
        return withKey
    }

    /** 解密返回 API Key；未配置时返回 null。 */
    fun apiKey(): String? = load()?.sealedApiKey?.takeIf(String::isNotBlank)?.let { sealed ->
        runCatching {
            String(cipher.decrypt(Base64Codec.decode(sealed), AAD_BYTES), Charsets.UTF_8)
        }.onFailure { RavenLog.w("NovelTtsSourceStore", "Unable to open voice credentials") }.getOrNull()
    }

    fun clear() {
        synchronized(lock) { storage.remove(KEY_CONFIG) }
    }

    private fun sealKey(plaintext: String): String =
        Base64Codec.encode(cipher.encrypt(plaintext.toByteArray(Charsets.UTF_8), AAD_BYTES))

    companion object {
        const val DEFAULT_PREFS_NAME: String = "raven_novel_tts_vault_v1"
        const val MIN_API_KEY_LENGTH: Int = 8
        private const val KEY_CONFIG: String = "novel_tts:source:v1"
        private val AAD_BYTES: ByteArray = "raven-novel-tts-source:v1".toByteArray(Charsets.UTF_8)

        const val DEFAULT_EDGE_VOICE_ID: String = "zh-CN-XiaoxiaoNeural"
        val DEFAULT_EDGE_VOICES: List<String> = listOf(
            "zh-CN-XiaoxiaoNeural",
            "zh-CN-YunxiNeural",
            "zh-CN-YunjianNeural",
            "zh-CN-XiaoyiNeural",
            "zh-CN-YunyangNeural",
            "zh-TW-HsiaoChenNeural",
            "zh-HK-HiuGaaiNeural",
            "ja-JP-NanamiNeural",
            "en-US-AriaNeural",
        )

        fun normalize(config: NovelTtsSourceConfig): NovelTtsSourceConfig {
            if (config.kind == NovelTtsSourceKind.EDGE_TTS) {
                val voices = config.voiceIds.map(String::trim).filter(String::isNotEmpty).distinct()
                    .ifEmpty { DEFAULT_EDGE_VOICES }
                val selected = config.selectedVoiceId.trim().ifBlank { DEFAULT_EDGE_VOICE_ID }
                val resolvedVoices = if (selected in voices) voices else listOf(selected) + voices
                return config.copy(
                    endpointUrl = "",
                    sealedApiKey = "",
                    voiceIds = resolvedVoices,
                    selectedVoiceId = selected,
                )
            }
            val trimmedUrl = config.endpointUrl.trim().substringBefore('?').substringBefore('#').trimEnd('/')
            if (trimmedUrl.isNotEmpty()) {
                require(UrlSanitizer.isHttpsUrl(trimmedUrl)) { "音源地址必须使用 HTTPS 协议" }
            }
            val voices = config.voiceIds.map(String::trim).filter(String::isNotEmpty).distinct()
            val selected = config.selectedVoiceId.trim()
            require(selected.isEmpty() || selected in voices) { "选中的音色必须存在于音色列表中" }
            return config.copy(endpointUrl = trimmedUrl, voiceIds = voices, selectedVoiceId = selected)
        }
    }
}
