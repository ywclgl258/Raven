@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Owns one main-thread ExoPlayer, from surface attachment through background handoff and release. */
internal class VideoPlaybackEngine(
    private val appContext: Context,
    private val state: MutableStateFlow<PlayerEngineState>,
    private val linkSpeedEstimator: LinkSpeedEstimator,
    private val clockMs: () -> Long,
    fallback: (String) -> Boolean,
    fallbackFromSubtitleMerge: () -> Boolean,
    suggestDowngrade: (String) -> Boolean = { false },
) {
    var player: ExoPlayer? = null
        private set
    private var repeatOne = false
    private val volumeBoost = PlayerVolumeBoost()
    val stallTracker = StallTracker(clockMs)
    val presentation = PlayerVideoPresentation(state, clockMs, fallback, suggestDowngrade)
    val loop = PlayerLoopController(state, { player }) { syncSnapshot() }
    val backgroundPlayback = PlayerBackgroundPlayback(
        context = appContext,
        onVideoTrackRestored = presentation::reset,
        onStartFailed = { notice -> state.update { it.copy(lastNotice = notice) } },
    )
    private val playerListener = PlayerEngineListener(
        state = state,
        player = { player },
        presentation = presentation,
        stallTracker = stallTracker,
        clockMs = clockMs,
        syncSnapshot = ::syncSnapshot,
        fallback = fallback,
        repeatLoopAtEnd = loop::evaluateLoopTick,
        fallbackFromSubtitleMerge = fallbackFromSubtitleMerge,
        onAudioSessionChanged = volumeBoost::onAudioSessionIdChanged,
    )

    fun beginBackgroundPlayback(
        sessionActivity: PendingIntent,
        title: String,
        artworkUrl: String,
        checkpointProgress: (force: Boolean) -> Unit,
    ): Boolean {
        val exo = player ?: return false
        val playback = state.value
        return backgroundPlayback.start(
            exo, playback.siteId, playback.isOffline, sessionActivity, title, artworkUrl, checkpointProgress,
        )
    }

    fun stopForAudio() {
        player?.pause()
        backgroundPlayback.stop()
    }

    fun play() {
        val exo = player ?: return
        prepareForPlay(exo, restartAtFirstTrack = false)
        exo.playWhenReady = true
        exo.play()
        syncSnapshot()
    }

    fun pause() {
        player?.pause()
        syncSnapshot()
    }

    fun togglePlayPause() {
        val exo = player ?: return
        if (shouldPauseOnToggle(exo)) {
            exo.pause()
            syncSnapshot()
        } else {
            play()
        }
    }

    fun seekTo(positionMs: Long, exact: Boolean = false) = seek(positionMs, exact)

    private fun seek(positionMs: Long, exact: Boolean) {
        val exo = player ?: return
        val clamped = clampSeekPositionMs(positionMs, exo.duration)
        // Cancel the loop before seeking outside it so B cannot fire during the seek.
        if (!state.value.loopRange.contains(clamped)) loop.clearLoop()
        if (exact) exo.seekExactlyTo(clamped) else exo.seekTo(clamped)
        syncSnapshot()
    }

    fun seekBy(deltaMs: Long) {
        val current = player?.currentPosition ?: state.value.positionMs
        seek(current + deltaMs, exact = true)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        player?.setPlaybackSpeed(clamped)
        state.update { it.copy(playbackSpeed = clamped) }
    }

    /** Session-level single-item loop; keeps the current video replaying without queue advance. */
    fun setRepeatMode(repeatOne: Boolean) {
        this.repeatOne = repeatOne
        player?.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    /** Live decode statistics for the diagnostics HUD (main-thread snapshot). */
    fun diagnostics(): PlayerPlaybackDiagnostics? {
        val exo = player ?: return null
        val format = exo.videoFormat
        val counters = exo.videoDecoderCounters
        val size = exo.videoSize
        val meterKbps = tryMediaOperation("PlaybackDiagnostics", "Unable to read bandwidth estimate") {
            linkSpeedEstimator.meter.bitrateEstimate / 1_000L
        }?.toInt() ?: 0
        return PlayerPlaybackDiagnostics(
            width = size.width,
            height = size.height,
            frameRate = format?.frameRate ?: 0f,
            mimeType = format?.sampleMimeType,
            codecs = format?.codecs,
            droppedFrames = counters?.droppedBufferCount ?: 0,
            bandwidthKbps = meterKbps.takeIf { it > 0 } ?: linkSpeedEstimator.estimateKbps(),
            bufferedMs = (exo.bufferedPosition - exo.currentPosition).coerceAtLeast(0L),
        )
    }

    /** Configures Android native `LoudnessEnhancer` volume boost (`100..200`, `100` releases). */
    fun setVolumeBoostPercent(percent: Int) {
        val sessionId = player?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
        val clamped = volumeBoost.setBoostPercent(percent, sessionId)
        state.update { it.copy(volumeBoostPercent = clamped) }
    }

    /**
     * Observes buffering health and returns the next lower stream when a stall policy fires.
     * Playback stays on the current stream unless a strictly lower tier exists and the user
     * confirms the downgrade through [PlayerSessionController.applyStallDowngrade].
     */
    fun evaluateStallTick(): VideoStream? {
        val snapshot = state.value
        if (snapshot.isOffline || snapshot.isLocal) return null
        val exo = player ?: return null
        val decision = stallTracker.evaluate(
            positionMs = exo.currentPosition.coerceAtLeast(0L),
            isBuffering = exo.playbackState == Player.STATE_BUFFERING && exo.playWhenReady,
            nowMs = clockMs(),
        )
        if (decision !is StallDecision.Downgrade) return null
        val current = snapshot.currentStream ?: return null
        val lower = StreamSelector.lower(snapshot.availableStreams, current) ?: return null
        stallTracker.recordPrompt()
        return lower
    }

    fun selectAudioTrack(groupIndex: Int, trackIndex: Int) {
        player?.let { PlayerTrackSelectorBridge.select(it, C.TRACK_TYPE_AUDIO, groupIndex, trackIndex) }
    }

    fun currentPositionMs(): Long = player?.currentPosition?.coerceAtLeast(0L) ?: state.value.positionMs

    fun syncSnapshot(clearError: Boolean = false) {
        val exo = player ?: return
        presentation.snapshot(exo, clearError, displayingVideo = backgroundPlayback.request == null)
    }

    fun release(closeMediaSources: () -> Unit) {
        loop.clearLoop()
        repeatOne = false
        volumeBoost.release()
        backgroundPlayback.release()
        closeMediaSources()
        player?.removeListener(playerListener)
        player?.release()
        player = null
    }

    fun ensurePlayer(speed: Float): ExoPlayer {
        val existing = player
        if (existing != null) {
            // Reuse the attached video surface across quality switches.
            existing.setPlaybackSpeed(speed.coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED))
            return existing
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val memoryClassMb = (appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
            ?.memoryClass
            ?.coerceAtLeast(64)
            ?: 256
        val renderersFactory = DefaultRenderersFactory(appContext)
            .setEnableDecoderFallback(true)
        val trackSelector = PlayerTrackSelectorBridge.createSelector(appContext)

        val created = ExoPlayer.Builder(appContext, renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(BufferPlanner.createUnifiedLoadControl(memoryClassMb))
            .setBandwidthMeter(linkSpeedEstimator.meter)
            .setSeekParameters(SeekParameters.CLOSEST_SYNC)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setPlaybackSpeed(speed.coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED))
                repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                addListener(playerListener)
            }
        player = created
        backgroundPlayback.attachPlayer(created)
        if (volumeBoost.boostPercent > PlayerVolumeBoost.MIN_PERCENT) {
            volumeBoost.onAudioSessionIdChanged(created.audioSessionId)
        }
        return created
    }
}

// Step controls and A–B loops need the requested timestamp even across long keyframe gaps.
internal fun ExoPlayer.seekExactlyTo(positionMs: Long) {
    val previous = seekParameters
    setSeekParameters(SeekParameters.EXACT)
    try {
        seekTo(positionMs)
    } finally {
        setSeekParameters(previous)
    }
}
