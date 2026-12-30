@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.v2.player

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import android.view.TextureView
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.playback.ProxyLoopbackDataSourceFactory
import com.raven.app.shared.bridge.port.VideoAbLoop
import com.raven.app.shared.bridge.port.VideoMediaRequest
import com.raven.app.shared.bridge.port.VideoPlaybackStatus
import com.raven.app.shared.bridge.port.VideoPlayerPort
import com.raven.app.shared.bridge.port.VideoPlayerSnapshot
import com.raven.app.shared.bridge.port.VideoSubtitleStyle
import com.raven.app.shared.bridge.port.VideoSubtitleTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Testable backend over ExoPlayer + `LoudnessEnhancer` for JVM unit testing without an Android Looper. */
internal interface Media3PlayerBackend : AutoCloseable {
    fun load(request: VideoMediaRequest)
    fun attachTextureView(view: TextureView)
    fun detachTextureView(view: TextureView)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setSpeed(speed: Float)
    fun setVolume(volumePercent: Int, boostGainMillibels: Int)
    fun setMuted(muted: Boolean)
    fun selectSubtitle(track: VideoSubtitleTrack?)
    fun setSubtitleStyle(style: VideoSubtitleStyle)
    fun stop()
    override fun close()
}

private class ExoPlayerMedia3Backend(
    context: Context,
    private val mediaSourceFactory: ProxyLoopbackDataSourceFactory,
    private val onStatusUpdate: (status: VideoPlaybackStatus, durationMs: Long, bufferedMs: Long, error: String?) -> Unit,
) : Media3PlayerBackend {
    private val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext).build()
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var activeGainMb: Int = 0
    private var muted: Boolean = false
    private var lastVolumeFraction: Float = 1.0f

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            emitSnapshot()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            emitSnapshot()
        }

        override fun onPlayerError(error: PlaybackException) {
            onStatusUpdate(
                VideoPlaybackStatus.ERROR,
                player.duration.takeIf { it > 0L } ?: 0L,
                player.bufferedPosition.takeIf { it > 0L } ?: 0L,
                error.message ?: "Media3 播放失败 (${error.errorCodeName})",
            )
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            bindLoudnessEnhancer(audioSessionId, activeGainMb)
        }
    }

    init {
        player.addListener(listener)
    }

    override fun load(request: VideoMediaRequest) {
        val subtitleConfigs = request.subtitles.mapNotNull { track ->
            val subUrl = track.url?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            MediaItem.SubtitleConfiguration.Builder(subUrl.toUri())
                .setId(track.id)
                .setLabel(track.label)
                .setLanguage(track.language.ifBlank { null })
                .setMimeType(track.mimeType ?: subtitleMimeType(subUrl))
                .build()
        }
        val mediaSource = mediaSourceFactory.buildMediaSource(
            uri = request.streamUrl,
            subtitles = subtitleConfigs,
            forceHls = request.isHls,
        )
        player.setMediaSource(mediaSource)
        player.prepare()
        if (request.startPositionMs > 0L) player.seekTo(request.startPositionMs)
        // Auto-play starts inline and NEVER triggers fullscreen automatically.
        player.playWhenReady = true
        emitSnapshot()
    }

    override fun attachTextureView(view: TextureView) = player.setVideoTextureView(view)

    override fun detachTextureView(view: TextureView) = player.clearVideoTextureView(view)

    override fun play() {
        player.play()
        emitSnapshot()
    }

    override fun pause() {
        player.pause()
        emitSnapshot()
    }

    override fun seekTo(positionMs: Long) {
        player.seekTo(positionMs.coerceAtLeast(0L))
        emitSnapshot()
    }

    override fun setSpeed(speed: Float) {
        player.setPlaybackSpeed(speed)
    }

    override fun setVolume(volumePercent: Int, boostGainMillibels: Int) {
        lastVolumeFraction = volumePercent.coerceIn(0, 100) / 100f
        activeGainMb = boostGainMillibels.coerceIn(0, AndroidMedia3PlayerPort.MAX_GAIN_MILLIBELS)
        player.volume = if (muted) 0f else lastVolumeFraction
        bindLoudnessEnhancer(player.audioSessionId, activeGainMb)
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        player.volume = if (muted) 0f else lastVolumeFraction
    }

    override fun selectSubtitle(track: VideoSubtitleTrack?) {
        val builder = player.trackSelectionParameters.buildUpon()
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, track == null)
        if (track != null && track.language.isNotBlank()) {
            builder.setPreferredTextLanguage(track.language)
        }
        player.trackSelectionParameters = builder.build()
    }

    override fun setSubtitleStyle(style: VideoSubtitleStyle) = Unit

    override fun stop() {
        player.stop()
        emitSnapshot()
    }

    override fun close() {
        releaseEnhancer()
        player.removeListener(listener)
        player.release()
    }

    private fun emitSnapshot() {
        val status = when {
            player.playerError != null -> VideoPlaybackStatus.ERROR
            player.playbackState == Player.STATE_BUFFERING -> VideoPlaybackStatus.BUFFERING
            player.playbackState == Player.STATE_ENDED -> VideoPlaybackStatus.ENDED
            player.isPlaying -> VideoPlaybackStatus.PLAYING
            player.playbackState == Player.STATE_READY -> VideoPlaybackStatus.PAUSED
            else -> VideoPlaybackStatus.IDLE
        }
        onStatusUpdate(
            status,
            player.duration.takeIf { it > 0L } ?: 0L,
            player.bufferedPosition.takeIf { it > 0L } ?: 0L,
            player.playerError?.message,
        )
    }

    private fun bindLoudnessEnhancer(sessionId: Int, gainMb: Int) {
        if (gainMb <= 0 || sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId <= 0) {
            releaseEnhancer()
            return
        }
        try {
            val enhancer = loudnessEnhancer ?: LoudnessEnhancer(sessionId).also { loudnessEnhancer = it }
            enhancer.setTargetGain(gainMb)
            enhancer.enabled = true
        } catch (e: Exception) {
            RavenLog.w(TAG, "Unable to apply LoudnessEnhancer gain ($gainMb mB)", e)
            releaseEnhancer()
        }
    }

    private fun releaseEnhancer() {
        val existing = loudnessEnhancer ?: return
        loudnessEnhancer = null
        try {
            existing.enabled = false
        } catch (e: Exception) {
            RavenLog.w(TAG, "Unable to disable LoudnessEnhancer", e)
        } finally {
            existing.release()
        }
    }

    private fun subtitleMimeType(url: String): String {
        val path = url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
        }
    }

    private companion object {
        const val TAG = "ExoPlayerMedia3Backend"
    }
}

/**
 * Android [VideoPlayerPort] backed by Media3 ExoPlayer, [ProxyLoopbackDataSourceFactory]
 * (`raven-media-proxy` loopback + read-only `LegacyMedia3OfflineBridge`), `TextureView`,
 * `LoudnessEnhancer` (`100..200%`), and PiP handoff via [onRequestPip].
 */
class AndroidMedia3PlayerPort internal constructor(
    private val backendFactory: (
        onStatusUpdate: (VideoPlaybackStatus, Long, Long, String?) -> Unit,
    ) -> Media3PlayerBackend,
    private val onRequestPip: (() -> Unit)? = null,
) : VideoPlayerPort {
    constructor(
        context: Context,
        mediaSourceFactory: ProxyLoopbackDataSourceFactory,
        onRequestPip: (() -> Unit)? = null,
    ) : this(
        backendFactory = { callback ->
            ExoPlayerMedia3Backend(context, mediaSourceFactory, callback)
        },
        onRequestPip = onRequestPip,
    )

    private val _snapshot = MutableStateFlow(VideoPlayerSnapshot())
    override val snapshot: StateFlow<VideoPlayerSnapshot> = _snapshot.asStateFlow()

    private val backend: Media3PlayerBackend = backendFactory { status, durationMs, bufferedMs, error ->
        _snapshot.update { current ->
            current.copy(
                status = status,
                durationMs = durationMs,
                bufferedMs = bufferedMs,
                errorMessage = error,
            )
        }
    }

    fun attachTextureView(view: TextureView) = backend.attachTextureView(view)

    fun detachTextureView(view: TextureView) = backend.detachTextureView(view)

    override suspend fun load(request: VideoMediaRequest) {
        _snapshot.update {
            it.copy(
                status = VideoPlaybackStatus.BUFFERING,
                positionMs = request.startPositionMs.coerceAtLeast(0L),
                subtitles = request.subtitles,
                activeSubtitleId = null,
                errorMessage = null,
            )
        }
        try {
            backend.load(request)
        } catch (e: Exception) {
            _snapshot.update {
                it.copy(
                    status = VideoPlaybackStatus.ERROR,
                    errorMessage = e.message ?: "视频加载失败",
                )
            }
        }
    }

    override fun play() {
        backend.play()
        _snapshot.update { it.copy(status = VideoPlaybackStatus.PLAYING, errorMessage = null) }
    }

    override fun pause() {
        backend.pause()
        _snapshot.update { it.copy(status = VideoPlaybackStatus.PAUSED) }
    }

    override fun seekTo(positionMs: Long) {
        val duration = _snapshot.value.durationMs
        val clamped = if (duration > 0L) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        backend.seekTo(clamped)
        _snapshot.update { it.copy(positionMs = clamped) }
    }

    override fun seekBy(deltaMs: Long) = seekTo(_snapshot.value.positionMs + deltaMs)

    override fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        backend.setSpeed(clamped)
        _snapshot.update { it.copy(speed = clamped) }
    }

    override fun setVolume(volumePercent: Int, boostPercent: Int) {
        val clampedVol = volumePercent.coerceIn(0, 100)
        val clampedBoost = boostPercent.coerceIn(MIN_BOOST_PERCENT, MAX_BOOST_PERCENT)
        backend.setVolume(clampedVol, gainMillibelsFor(clampedBoost))
        _snapshot.update { it.copy(volumePercent = clampedVol, volumeBoostPercent = clampedBoost) }
    }

    override fun setMuted(muted: Boolean) {
        backend.setMuted(muted)
        _snapshot.update { it.copy(muted = muted) }
    }

    override fun selectSubtitle(trackId: String?) {
        val target = trackId?.let { id -> _snapshot.value.subtitles.firstOrNull { it.id == id } }
        backend.selectSubtitle(target)
        _snapshot.update { it.copy(activeSubtitleId = target?.id) }
    }

    override fun setSubtitleStyle(style: VideoSubtitleStyle) {
        backend.setSubtitleStyle(style)
        _snapshot.update { it.copy(subtitleStyle = style) }
    }

    override fun setAbLoop(loop: VideoAbLoop?) {
        _snapshot.update { it.copy(abLoop = loop) }
    }

    override fun setHardwareDecoding(enabled: Boolean) {
        _snapshot.update { it.copy(hardwareDecoding = enabled) }
    }

    override fun setDetachedWindow(detached: Boolean) {
        _snapshot.update { it.copy(detachedWindow = detached) }
        if (detached) onRequestPip?.invoke()
    }

    override fun setAlwaysOnTop(alwaysOnTop: Boolean) {
        _snapshot.update { it.copy(alwaysOnTop = alwaysOnTop) }
    }

    override fun stop() {
        backend.stop()
        _snapshot.update { it.copy(status = VideoPlaybackStatus.IDLE, positionMs = 0L) }
    }

    override fun close() = backend.close()

    companion object {
        const val MIN_SPEED: Float = 0.25f
        const val MAX_SPEED: Float = 3.0f
        const val MIN_BOOST_PERCENT: Int = 100
        const val MAX_BOOST_PERCENT: Int = 200
        const val MAX_GAIN_MILLIBELS: Int = 1_500

        /** Maps `100..200%` linearly to `0..1500 mB` (`0..15 dB`) for Android `LoudnessEnhancer`. */
        fun gainMillibelsFor(boostPercent: Int): Int {
            val clamped = boostPercent.coerceIn(MIN_BOOST_PERCENT, MAX_BOOST_PERCENT)
            return ((clamped - MIN_BOOST_PERCENT) * MAX_GAIN_MILLIBELS) / (MAX_BOOST_PERCENT - MIN_BOOST_PERCENT)
        }
    }
}
