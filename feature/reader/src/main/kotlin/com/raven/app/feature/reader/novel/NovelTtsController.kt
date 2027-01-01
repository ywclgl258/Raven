package com.raven.app.feature.reader.novel

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class NovelTtsState(
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    val currentBlockIndex: Int = -1,
    val currentPosition: Int = 0,
    val totalParagraphs: Int = 0,
    /** 当前音源：null = 系统 TTS；非空 = 第三方音源名。 */
    val sourceLabel: String? = null,
    val errorMessage: String? = null,
)

/**
 * 轻小说听书控制器：优先第三方 API 音源（[NovelApiTtsPlayer]），失败自动回退系统 TTS。
 */
internal class NovelTtsController(
    context: Context,
    private val apiPlayer: NovelApiTtsPlayer? = null,
    private val enableMediaService: Boolean = true,
) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(NovelTtsState())
    val state: StateFlow<NovelTtsState> = _state.asStateFlow()

    private var tts: TextToSpeech? = null
    private var ready = false
    private var queue: List<Pair<Int, String>> = emptyList()
    private var cursor: Int = 0
    private var speechRate: Float = 1.0f
    private var voiceName: String = ""
    private var currentBookTitle: String = ""
    private var currentChapterTitle: String = ""
    private var onFinishedCallback: (() -> Unit)? = null
    /** API 回退标记：true 后本次会话不再尝试 API，直接走系统 TTS。 */
    @Volatile private var apiDisabled = false

    private val mediaActionListener: (NovelTtsMediaAction) -> Unit = { action ->
        when (action) {
            NovelTtsMediaAction.PLAY -> if (_state.value.isActive && !_state.value.isPlaying) togglePlayPause()
            NovelTtsMediaAction.PAUSE, NovelTtsMediaAction.NOISY -> if (_state.value.isActive && _state.value.isPlaying) togglePlayPause()
            NovelTtsMediaAction.TOGGLE -> togglePlayPause()
            NovelTtsMediaAction.NEXT -> skipStep(1)
            NovelTtsMediaAction.PREVIOUS -> skipStep(-1)
            NovelTtsMediaAction.STOP -> stop()
        }
    }

    fun start(
        paragraphs: List<Pair<Int, String>>,
        startBlockIndex: Int,
        speechRate: Float,
        bookTitle: String = "",
        chapterTitle: String = "",
        onChapterFinished: () -> Unit,
    ) {
        val cleaned = paragraphs.mapNotNull { (idx, text) ->
            text.trim().takeIf(String::isNotEmpty)?.let { idx to it }
        }
        if (cleaned.isEmpty()) {
            _state.update { it.copy(errorMessage = "当前章节没有可朗读的文本") }
            return
        }
        queue = cleaned
        cursor = cleaned.indexOfFirst { it.first >= startBlockIndex }.let { if (it >= 0) it else 0 }
        this.speechRate = speechRate.coerceIn(0.6f, 2.0f)
        this.currentBookTitle = bookTitle.trim()
        this.currentChapterTitle = chapterTitle.trim()
        onFinishedCallback = onChapterFinished
        _state.value = NovelTtsState(
            isActive = true,
            isPlaying = true,
            currentBlockIndex = cleaned[cursor].first,
            currentPosition = cursor,
            totalParagraphs = cleaned.size,
        )
        if (enableMediaService) NovelTtsMediaBridge.bind(mediaActionListener)
        syncMediaService(isPlaying = true)
        ensureEngineInitialized()
        speakCursor()
    }

    fun togglePlayPause() {
        val current = _state.value
        if (!current.isActive || queue.isEmpty()) return
        if (current.isPlaying) {
            tts?.stop()
            apiPlayer?.stop()
            _state.update { it.copy(isPlaying = false) }
            syncMediaService(isPlaying = false)
        } else {
            _state.update { it.copy(isPlaying = true, errorMessage = null) }
            syncMediaService(isPlaying = true)
            speakCursor()
        }
    }

    fun skipStep(delta: Int) {
        if (!_state.value.isActive || queue.isEmpty()) return
        cursor = (cursor + delta).coerceIn(0, queue.lastIndex)
        _state.update {
            it.copy(
                currentBlockIndex = queue[cursor].first,
                currentPosition = cursor,
                isPlaying = true,
                errorMessage = null,
            )
        }
        speakCursor()
    }

    fun updateSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.6f, 2.0f)
        tts?.setSpeechRate(speechRate)
        if (_state.value.isActive && _state.value.isPlaying) {
            speakCursor()
        }
    }

    fun updateVoice(name: String) {
        val engine = tts ?: return
        val applied = applyVoice(engine, name)
        voiceName = if (applied) name else ""
        if (!applied && _state.value.isActive && _state.value.isPlaying) speakCursor()
    }

    fun refreshApiSource() {
        apiPlayer?.refreshConfig()
        apiDisabled = false
    }

    private fun applyVoice(engine: TextToSpeech, name: String): Boolean {
        if (name.isBlank()) return false
        val voice = engine.voices?.firstOrNull { it.name == name } ?: return false
        return runCatching { engine.setVoice(voice) }.isSuccess
    }

    fun stop() {
        tts?.stop()
        apiPlayer?.stop()
        queue = emptyList()
        cursor = 0
        onFinishedCallback = null
        _state.value = NovelTtsState()
        if (enableMediaService) {
            NovelTtsMediaBridge.unbind(mediaActionListener)
            NovelTtsMediaService.stop(appContext)
        }
    }

    private fun syncMediaService(isPlaying: Boolean) {
        if (!enableMediaService) return
        val title = currentBookTitle.ifBlank { "轻小说听书" }
        val subtitle = buildString {
            if (currentChapterTitle.isNotBlank()) append(currentChapterTitle)
            if (queue.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append("${cursor + 1}/${queue.size}")
            }
        }
        NovelTtsMediaService.update(appContext, title, subtitle, isPlaying)
    }

    fun release() {
        stop()
        tts?.shutdown()
        tts = null
        ready = false
    }

    private fun advanceOrFinish() {
        if (cursor + 1 < queue.size) {
            cursor += 1
            _state.update {
                it.copy(currentBlockIndex = queue[cursor].first, currentPosition = cursor)
            }
            speakCursor()
        } else {
            val cb = onFinishedCallback
            stop()
            cb?.invoke()
        }
    }

    private fun ensureEngineInitialized() {
        if (tts != null) return
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                tts?.setSpeechRate(speechRate)
                if (voiceName.isNotBlank()) tts?.let { applyVoice(it, voiceName) }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        val seq = utteranceId?.toIntOrNull() ?: return
                        if (seq != cursor || !_state.value.isActive || !_state.value.isPlaying) return
                        advanceOrFinish()
                    }

                    @Deprecated("Deprecated in Android API")
                    override fun onError(utteranceId: String?) {
                        _state.update { it.copy(isPlaying = false, errorMessage = "语音朗读引擎出错") }
                    }
                })
            } else {
                _state.update { it.copy(isActive = false, isPlaying = false, errorMessage = "系统语音引擎初始化失败") }
            }
        }
    }

    private fun speakCursor() {
        if (!_state.value.isActive || !_state.value.isPlaying || cursor !in queue.indices) return
        val text = queue[cursor].second
        // API 音源优先；失败或未启用时回退系统 TTS。
        if (!apiDisabled && apiPlayer?.isActive == true) {
            apiPlayer.prefetch(queue.getOrNull(cursor + 1)?.second.orEmpty(), speechRate)
            val accepted = apiPlayer.speak(
                text,
                onDone = {
                    if (_state.value.isActive && _state.value.isPlaying) advanceOrFinish()
                },
                onFailed = { reason ->
                    apiDisabled = true
                    apiPlayer.stop()
                    _state.update { it.copy(sourceLabel = null, errorMessage = "在线音源失败（$reason），已回退系统朗读") }
                    ensureEngineInitialized()
                    speakCursor()
                },
                speechRate = speechRate,
            )
            if (accepted) {
                _state.update { it.copy(sourceLabel = apiPlayer.config?.kind?.label) }
                return
            }
        }
        ensureEngineInitialized()
        if (ready) {
            val engine = tts ?: return
            engine.setSpeechRate(speechRate)
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, cursor.toString())
        }
    }
}
