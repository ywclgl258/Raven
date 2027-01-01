package com.raven.app.feature.reader.novel

import com.raven.app.core.network.executeExternalExchange
import com.raven.app.core.security.NovelTtsSourceConfig
import com.raven.app.core.security.NovelTtsSourceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** 单段文本的合成结果（MP3 字节流）。 */
sealed interface NovelTtsSynthesisResult {
    data class Audio(val bytes: ByteArray) : NovelTtsSynthesisResult
    data class Failure(val reason: String) : NovelTtsSynthesisResult
}

/**
 * 第三方 TTS API 合成器：把一段文本合成为音频字节流。
 * 支持来源见 [NovelTtsSourceKind]；每次合成 ≤ 500 字（各 API 上限中最小值）。
 */
internal class NovelApiTtsSynthesizer(
    private val apiClient: RavenHttpClient,
    private val edgeTtsClient: EdgeTtsClient? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun synthesize(
        config: NovelTtsSourceConfig,
        apiKey: String,
        text: String,
        speechRate: Float = 1.0f,
    ): NovelTtsSynthesisResult = withContext(Dispatchers.IO) {
        val trimmed = text.trim().take(MAX_TEXT_LENGTH)
        if (trimmed.isEmpty()) return@withContext NovelTtsSynthesisResult.Failure("空文本")
        try {
            execute(config, apiKey, trimmed, speechRate)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            NovelTtsSynthesisResult.Failure("网络请求失败: ${error.message ?: "未知错误"}")
        }
    }

    private suspend fun execute(
        config: NovelTtsSourceConfig,
        apiKey: String,
        text: String,
        speechRate: Float,
    ): NovelTtsSynthesisResult {
        if (config.kind == NovelTtsSourceKind.EDGE_TTS) {
            val edge = edgeTtsClient ?: return NovelTtsSynthesisResult.Failure("Edge 神经语音未初始化")
            return edge.synthesize(text, config.selectedVoiceId, speechRate)
        }
        val request = when (config.kind) {
            NovelTtsSourceKind.OPENAI_COMPATIBLE, NovelTtsSourceKind.QWEN -> openAiRequest(config, apiKey, text)
            NovelTtsSourceKind.FISH_AUDIO -> fishRequest(config, apiKey, text)
            NovelTtsSourceKind.MINIMAX -> minimaxRequest(config, apiKey, text)
            NovelTtsSourceKind.EDGE_TTS -> error("Handled above")
        }
        return executeExternalExchange(apiClient, request, followRedirects = true) { response ->
            val body = response.body.bytes()
            if (!response.isSuccessful) {
                return@executeExternalExchange NovelTtsSynthesisResult.Failure("API 返回 ${response.code}")
            }
            if (response.header("Content-Type")?.contains("application/json") == true) {
                return@executeExternalExchange NovelTtsSynthesisResult.Failure("API 返回错误: ${body.toString(Charsets.UTF_8).take(200)}")
            }
            if (body.size < MIN_AUDIO_BYTES) {
                return@executeExternalExchange NovelTtsSynthesisResult.Failure("音频数据过小，疑似错误响应")
            }
            NovelTtsSynthesisResult.Audio(body)
        }
    }

    private fun openAiRequest(config: NovelTtsSourceConfig, apiKey: String, text: String): Request {
        val endpoint = config.endpointUrl.trimEnd('/') + if (config.kind == NovelTtsSourceKind.QWEN) "/audio/speech" else ""
        val payload = buildJsonObject {
            put("model", if (config.kind == NovelTtsSourceKind.QWEN) "qwen-tts-latest" else "tts-1")
            put("input", text)
            put("voice", config.selectedVoiceId)
            put("response_format", "mp3")
        }
        return Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
    }

    private fun fishRequest(config: NovelTtsSourceConfig, apiKey: String, text: String): Request {
        val payload = buildJsonObject {
            put("text", text)
            put("reference_id", config.selectedVoiceId)
        }
        return Request.Builder()
            .url(config.endpointUrl.trimEnd('/'))
            .header("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
    }

    private fun minimaxRequest(config: NovelTtsSourceConfig, apiKey: String, text: String): Request {
        val payload = buildJsonObject {
            put("model", "speech-01-turbo")
            put("text", text)
            put("voice_setting", buildJsonObject {
                put("voice_id", config.selectedVoiceId)
                put("speed", 1.0)
            })
            put("audio_setting", buildJsonObject { put("format", "mp3") })
        }
        return Request.Builder()
            .url(config.endpointUrl.trimEnd('/'))
            .header("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
    }

    private companion object {
        const val MAX_TEXT_LENGTH: Int = 500
        const val MIN_AUDIO_BYTES: Int = 256
    }
}
