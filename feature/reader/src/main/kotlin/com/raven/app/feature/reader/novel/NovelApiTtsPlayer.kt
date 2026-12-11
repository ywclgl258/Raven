package com.raven.app.feature.reader.novel

import android.media.AudioAttributes
import android.media.MediaPlayer
import com.raven.app.core.security.NovelTtsSourceConfig
import com.raven.app.core.security.NovelTtsSourceStore
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 第三方 API 听书播放器：合成一段 → MediaPlayer 播放，同时预取下一段减少停顿。
 * 合成失败时通过 [onFailed] 通知控制器回退系统 TTS。
 */
internal class NovelApiTtsPlayer(
    private val synthesizer: NovelApiTtsSynthesizer,
    private val cacheDir: File,
    private val sourceStore: NovelTtsSourceStore,
) {
    private val fileSeq = AtomicInteger(0)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var player: MediaPlayer? = null
    private var currentFile: File? = null
    private var prefetchJob: Job? = null
    /** 递增后旧的一次播放（含尚未落盘的缓存段）即作废，避免 stop 后仍起播。 */
    private val playbackToken = AtomicInteger(0)
    @Volatile private var prefetchedBytes: ByteArray? = null
    @Volatile private var prefetchedText: String? = null

    /** 当前生效的配置快照；null 表示未配置 API 音源。 */
    @Volatile var config: NovelTtsSourceConfig? = sourceStore.load()
        private set

    val isActive: Boolean get() = config?.isConfigured == true

    fun refreshConfig() {
        config = sourceStore.load()
    }

    /**
     * 播放一段文本。onDone 在当前段播放完成后回调。
     * 命中预取缓存时直接播放；否则现场合成。失败回调 onFailed 并返回 false。
     */
    fun speak(text: String, onDone: () -> Unit, onFailed: (String) -> Unit): Boolean {
        if (!isActive) return false
        val cached = prefetchedBytes?.takeIf { prefetchedText == text }
        prefetchJob?.cancel()
        prefetchedBytes = null
        prefetchedText = null
        val token = playbackToken.incrementAndGet()
        if (cached != null) {
            // 缓存命中同样要写盘并启动解码器，不能在调用方（阅读页主线程）同步执行。
            scope.launch { playBytes(cached, token, onDone, onFailed) }
            return true
        }
        val active = config ?: return false
        scope.launch {
            // AndroidKeyStore 解密不能在主线程做：缓存未命中时每段朗读都会走到这里。
            val apiKey = sourceStore.apiKey() ?: run {
                if (token == playbackToken.get()) onFailed("API Key 读取失败")
                return@launch
            }
            when (val result = synthesizer.synthesize(active, apiKey, text)) {
                is NovelTtsSynthesisResult.Failure ->
                    if (token == playbackToken.get()) onFailed(result.reason)
                is NovelTtsSynthesisResult.Audio -> playBytes(result.bytes, token, onDone, onFailed)
            }
        }
        return true
    }

    /** 预取下一段音频字节到内存。 */
    fun prefetch(text: String) {
        val active = config?.takeIf(NovelTtsSourceConfig::isConfigured) ?: return
        if (text.isBlank()) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            // 同上：凭据解密放到 IO，避免每段预取都卡主线程。
            val apiKey = sourceStore.apiKey() ?: return@launch
            val result = synthesizer.synthesize(active, apiKey, text)
            if (result is NovelTtsSynthesisResult.Audio) {
                prefetchedBytes = result.bytes
                prefetchedText = text
            }
        }
    }

    private fun playBytes(
        bytes: ByteArray,
        token: Int,
        onDone: () -> Unit,
        onFailed: (String) -> Unit,
    ) {
        if (token != playbackToken.get()) return
        val file = File(cacheDir, "novel_tts_${fileSeq.incrementAndGet()}.mp3").also { it.writeBytes(bytes) }
        val mediaPlayer = MediaPlayer()
        try {
            mediaPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            mediaPlayer.setDataSource(file.absolutePath)
            mediaPlayer.setOnCompletionListener {
                cleanup()
                onDone()
            }
            mediaPlayer.setOnErrorListener { _, _, _ ->
                cleanup()
                onFailed("音频播放失败")
                true
            }
            mediaPlayer.prepare()
            currentFile = file
            player = mediaPlayer
            // 落盘与 prepare 期间可能已被 stop 或新一段作废；赋值后再校验，避免 stop 后仍起播。
            if (token != playbackToken.get()) {
                cleanup()
                return
            }
            mediaPlayer.start()
        } catch (e: Exception) {
            mediaPlayer.release()
            file.delete()
            if (token == playbackToken.get()) onFailed("音频播放失败: ${e.message ?: "未知错误"}")
        }
    }

    fun stop() {
        playbackToken.incrementAndGet()
        prefetchJob?.cancel()
        prefetchJob = null
        player?.let { p ->
            runCatching { p.stop() }
            p.release()
        }
        player = null
        cleanup()
    }

    private fun cleanup() {
        player?.release()
        player = null
        currentFile?.delete()
        currentFile = null
    }
}
