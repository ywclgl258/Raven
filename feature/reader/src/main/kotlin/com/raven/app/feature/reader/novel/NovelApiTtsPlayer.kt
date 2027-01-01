package com.raven.app.feature.reader.novel

import android.media.AudioAttributes
import android.media.MediaPlayer
import com.raven.app.core.security.NovelTtsSourceConfig
import com.raven.app.core.security.NovelTtsSourceStore
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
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
    private val playerLock = Any()

    private var player: MediaPlayer? = null
    private var currentFile: File? = null
    @Volatile private var speakJob: Job? = null
    @Volatile private var prefetchJob: Job? = null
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
    fun speak(
        text: String,
        onDone: () -> Unit,
        onFailed: (String) -> Unit,
        speechRate: Float = 1.0f,
    ): Boolean {
        val active = config?.takeIf(NovelTtsSourceConfig::isConfigured) ?: return false
        val cached = prefetchedBytes?.takeIf { prefetchedText == text }
        speakJob?.cancel()
        prefetchJob?.cancel()
        prefetchedBytes = null
        prefetchedText = null
        val token = playbackToken.incrementAndGet()
        if (cached != null) {
            // 缓存命中同样要写盘并启动解码器，不能在调用方（阅读页主线程）同步执行。
            speakJob = scope.launch { playBytes(cached, token, onDone, onFailed) }
            return true
        }
        speakJob = scope.launch {
            val apiKey = if (active.kind == com.raven.app.core.security.NovelTtsSourceKind.EDGE_TTS) {
                ""
            } else {
                // AndroidKeyStore 解密不能在主线程做：缓存未命中时每段朗读都会走到这里。
                sourceStore.apiKey() ?: run {
                    if (token == playbackToken.get()) onFailed("API Key 读取失败")
                    return@launch
                }
            }
            when (val result = synthesizer.synthesize(active, apiKey, text, speechRate)) {
                is NovelTtsSynthesisResult.Failure ->
                    if (token == playbackToken.get()) onFailed(result.reason)
                is NovelTtsSynthesisResult.Audio -> playBytes(result.bytes, token, onDone, onFailed)
            }
        }
        return true
    }

    /** 预取下一段音频字节到内存。 */
    fun prefetch(text: String, speechRate: Float = 1.0f) {
        val active = config?.takeIf(NovelTtsSourceConfig::isConfigured) ?: return
        if (text.isBlank()) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            val apiKey = if (active.kind == com.raven.app.core.security.NovelTtsSourceKind.EDGE_TTS) {
                ""
            } else {
                // 同上：凭据解密放到 IO，避免每段预取都卡主线程。
                sourceStore.apiKey() ?: return@launch
            }
            val result = synthesizer.synthesize(active, apiKey, text, speechRate)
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
        val file = File(cacheDir, "novel_tts_${fileSeq.incrementAndGet()}.mp3")
        var mediaPlayer: MediaPlayer? = null
        var attached = false
        try {
            file.writeBytes(bytes)
            if (token != playbackToken.get()) {
                file.delete()
                return
            }
            val mp = MediaPlayer()
            mediaPlayer = mp
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                cleanup(mp, file)
                if (token == playbackToken.get()) onDone()
            }
            mp.setOnErrorListener { _, _, _ ->
                cleanup(mp, file)
                if (token == playbackToken.get()) onFailed("音频播放失败")
                true
            }
            mp.prepare()
            val started = synchronized(playerLock) {
                // 落盘与 prepare 期间可能已被 stop 或新一段作废；在同一锁内校验并起播，消除与 stop 的竞态。
                if (token != playbackToken.get()) {
                    false
                } else {
                    releaseCurrentLocked(stopFirst = true)
                    currentFile = file
                    player = mp
                    attached = true
                    mp.start()
                    true
                }
            }
            if (!started) {
                cleanupLocal(mp, file)
            }
        } catch (ce: CancellationException) {
            if (attached) cleanup(mediaPlayer, file) else cleanupLocal(mediaPlayer, file)
            throw ce
        } catch (e: Exception) {
            if (attached) cleanup(mediaPlayer, file) else cleanupLocal(mediaPlayer, file)
            if (token == playbackToken.get()) onFailed("音频播放失败: ${e.message ?: "未知错误"}")
        }
    }

    fun stop() {
        playbackToken.incrementAndGet()
        speakJob?.cancel()
        speakJob = null
        prefetchJob?.cancel()
        prefetchJob = null
        synchronized(playerLock) {
            releaseCurrentLocked(stopFirst = true)
        }
    }

    fun close() {
        stop()
    }

    private fun releaseCurrentLocked(stopFirst: Boolean) {
        player?.let { p ->
            if (stopFirst) runCatching { p.stop() }
            runCatching { p.release() }
        }
        player = null
        currentFile?.delete()
        currentFile = null
    }

    private fun cleanup(targetPlayer: MediaPlayer?, targetFile: File?) {
        synchronized(playerLock) {
            if (targetPlayer != null && player === targetPlayer) {
                runCatching { targetPlayer.release() }
                player = null
            }
            if (targetFile != null && currentFile === targetFile) {
                targetFile.delete()
                currentFile = null
            }
        }
    }

    private fun cleanupLocal(targetPlayer: MediaPlayer?, targetFile: File) {
        targetPlayer?.let { runCatching { it.release() } }
        targetFile.delete()
    }
}
