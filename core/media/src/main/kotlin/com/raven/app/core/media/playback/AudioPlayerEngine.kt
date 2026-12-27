@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Owns the audio ExoPlayer, its listener and the main-thread position ticker. */
internal class AudioPlayerEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val timer: AudioSleepTimer,
    private val currentWork: () -> AudioWorkPlayback?,
    private val onTrackChanged: () -> Unit,
    private val progressRecorder: AudioProgressRecorder,
    private val allowProgress: (AudioPlaybackState) -> Boolean,
) {
    var player: ExoPlayer? = null
        private set
    /** Set by the controller after construction to attach audio effects to the live session. */
    var onAudioSessionIdChanged: ((Int) -> Unit)? = null
    private var tickerJob: Job? = null
    private var lastErrorMessage: String? = null
    private var seekStepMs: Long = AudioPlaybackController.DEFAULT_SEEK_STEP_MS

    private val _state = MutableStateFlow<AudioPlaybackState?>(null)
    val state = _state.asStateFlow()
    private val _repeatMode = MutableStateFlow(AudioRepeatMode.SEQUENTIAL)
    val repeatMode = _repeatMode.asStateFlow()
    private val _shuffleMode = MutableStateFlow(false)
    val shuffleMode = _shuffleMode.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) resetError()
            player?.setWakeMode(if (isPlaying) C.WAKE_MODE_NETWORK else C.WAKE_MODE_NONE)
            sync()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) resetError()
            timer.onPlaybackStateChanged(playbackState)
            sync()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = sync()

        // Media3 (handleAudioFocus = true) pauses on transient focus loss and auto-resumes on
        // regain, so notifications or other short interruptions never become a permanent pause.
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = sync()

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (timer.onTrackTransition(reason)) {
                player?.pause()
                player?.setWakeMode(C.WAKE_MODE_NONE)
            }
            onTrackChanged()
            sync()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _repeatMode.value = AudioRepeatMode.fromExoRepeatMode(repeatMode)
            sync()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _shuffleMode.value = shuffleModeEnabled
            sync()
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = sync()

        override fun onPlayerError(error: PlaybackException) {
            RavenLog.w("AudioPlayback", "Playback error ${error.errorCodeName}", error)
            lastErrorMessage = "播放失败（${error.errorCodeName}），请换轨或重试"
            _state.update { it?.copy(errorMessage = lastErrorMessage) }
        }
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onAudioSessionIdChanged(
            eventTime: AnalyticsListener.EventTime,
            audioSessionId: Int,
        ) {
            if (audioSessionId != C.AUDIO_SESSION_ID_UNSET) onAudioSessionIdChanged?.invoke(audioSessionId)
        }
    }

    fun createPlayer(): ExoPlayer {
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        return ExoPlayer.Builder(context)
            .setAudioAttributes(attributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(seekStepMs)
            .setSeekForwardIncrementMs(seekStepMs)
            .build()
            .also {
                it.addListener(listener)
                it.addAnalyticsListener(analyticsListener)
                player = it
            }
    }

    fun onWorkChanged(work: AudioWorkPlayback) {
        resetError()
        val key = "${work.siteId.value}:${work.mediaId}"
        _state.update { previous -> previous?.takeIf { it.compositeKey == key }?.copy(errorMessage = null) }
    }

    fun resetError() {
        lastErrorMessage = null
    }

    fun clearError() {
        resetError()
        _state.update { it?.copy(errorMessage = null) }
    }

    fun setRepeatMode(mode: AudioRepeatMode) {
        _repeatMode.value = mode
        player?.repeatMode = mode.toExoRepeatMode()
        sync()
    }

    fun setShuffleMode(enabled: Boolean) {
        _shuffleMode.value = enabled
        player?.shuffleModeEnabled = enabled
        sync()
    }

    fun sync(forceSave: Boolean = false) {
        val exo = player ?: return
        val pollMs = publish(exo, forceSave)
        if (pollMs == 0 || tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            var next = pollMs
            while (isActive && next > 0) {
                delay(next.toLong())
                if (exo !== player) break
                next = publish(exo, false)
            }
        }
    }

    private fun publish(exo: ExoPlayer, forceSave: Boolean): Int {
        val work = currentWork() ?: return 0
        val sample = AudioPlaybackSample(
            work.streams.size, exo.currentMediaItemIndex, exo.currentPosition, exo.duration,
            exo.playbackState, exo.playWhenReady, exo.isPlaying, forceSave,
        )
        val tick = progressRecorder.project(work.siteId, work.mediaId, sample)
        val snapshot = AudioPlaybackState(
            siteId = work.siteId,
            mediaId = work.mediaId,
            workUrl = work.workUrl,
            title = work.title,
            coverUrl = work.coverUrl,
            trackLabels = work.trackLabels,
            currentTrackIndex = tick.track,
            isPlaying = sample.playing,
            isBuffering = tick.buffering,
            positionMs = tick.position,
            durationMs = tick.duration,
            speed = exo.playbackParameters.speed,
            errorMessage = lastErrorMessage,
            repeatMode = _repeatMode.value,
            isEnded = tick.ended,
            queueToken = work.queueToken,
            shuffleMode = exo.shuffleModeEnabled,
            isOffline = work.streams.getOrNull(tick.track)?.isLocalAudioFile == true,
        )
        _state.value = snapshot
        if (tick.history != AudioHistoryAction.SKIP && allowProgress(snapshot)) {
            progressRecorder.enqueue(snapshot, tick.history)
        }
        return tick.pollMs
    }

    fun stop() {
        resetError()
        tickerJob?.cancel()
        tickerJob = null
        player?.stop()
        player?.clearMediaItems()
        player?.setWakeMode(C.WAKE_MODE_NONE)
        _state.value = null
    }

    fun release() {
        player?.removeListener(listener)
        player?.removeAnalyticsListener(analyticsListener)
        player?.release()
        player = null
    }
}
