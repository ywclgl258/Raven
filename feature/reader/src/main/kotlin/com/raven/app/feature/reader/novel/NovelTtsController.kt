package com.raven.app.feature.reader.novel

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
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
    val errorMessage: String? = null,
)

internal class NovelTtsController(context: Context) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(NovelTtsState())
    val state: StateFlow<NovelTtsState> = _state.asStateFlow()

    private var tts: TextToSpeech? = null
    private var ready = false
    private var queue: List<Pair<Int, String>> = emptyList()
    private var cursor: Int = 0
    private var speechRate: Float = 1.0f
    private var onFinishedCallback: (() -> Unit)? = null

    fun start(
        paragraphs: List<Pair<Int, String>>,
        startBlockIndex: Int,
        speechRate: Float,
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
        onFinishedCallback = onChapterFinished
        _state.value = NovelTtsState(
            isActive = true,
            isPlaying = true,
            currentBlockIndex = cleaned[cursor].first,
            currentPosition = cursor,
            totalParagraphs = cleaned.size,
        )
        ensureEngineInitialized()
    }

    fun togglePlayPause() {
        val current = _state.value
        if (!current.isActive || queue.isEmpty()) return
        if (current.isPlaying) {
            tts?.stop()
            _state.update { it.copy(isPlaying = false) }
        } else {
            _state.update { it.copy(isPlaying = true, errorMessage = null) }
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

    fun stop() {
        tts?.stop()
        queue = emptyList()
        cursor = 0
        onFinishedCallback = null
        _state.value = NovelTtsState()
    }

    fun release() {
        stop()
        tts?.shutdown()
        tts = null
        ready = false
    }

    private fun ensureEngineInitialized() {
        if (tts != null) {
            if (ready) speakCursor()
            return
        }
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                tts?.language = Locale.SIMPLIFIED_CHINESE
                tts?.setSpeechRate(speechRate)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        val seq = utteranceId?.toIntOrNull() ?: return
                        if (seq != cursor || !_state.value.isActive || !_state.value.isPlaying) return
                        if (cursor + 1 < queue.size) {
                            cursor += 1
                            _state.update {
                                it.copy(
                                    currentBlockIndex = queue[cursor].first,
                                    currentPosition = cursor,
                                )
                            }
                            speakCursor()
                        } else {
                            val cb = onFinishedCallback
                            stop()
                            cb?.invoke()
                        }
                    }

                    @Deprecated("Deprecated in Android API")
                    override fun onError(utteranceId: String?) {
                        _state.update { it.copy(isPlaying = false, errorMessage = "语音朗读引擎出错") }
                    }
                })
                if (_state.value.isActive && _state.value.isPlaying) speakCursor()
            } else {
                _state.update { it.copy(isActive = false, isPlaying = false, errorMessage = "系统语音引擎初始化失败") }
            }
        }
    }

    private fun speakCursor() {
        if (!ready || cursor !in queue.indices) return
        val engine = tts ?: return
        engine.setSpeechRate(speechRate)
        engine.speak(queue[cursor].second, TextToSpeech.QUEUE_FLUSH, null, cursor.toString())
    }
}
