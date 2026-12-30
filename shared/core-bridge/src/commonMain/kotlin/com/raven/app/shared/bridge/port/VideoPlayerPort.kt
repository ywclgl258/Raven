package com.raven.app.shared.bridge.port

import kotlinx.coroutines.flow.StateFlow

/** Subtitle track descriptor (embedded or external ASS/SRT/VTT). */
data class VideoSubtitleTrack(
    val id: String,
    val label: String,
    val language: String = "",
    val url: String? = null,
    val external: Boolean = false,
    val mimeType: String? = null,
)

/** Subtitle rendering style and timing offset parameters. */
data class VideoSubtitleStyle(
    val fontScale: Float = 1.0f,
    val offsetMs: Int = 0,
    val bottomMarginPercent: Int = 6,
    val bold: Boolean = false,
)

/** Validated A-B loop range (`0 <= startMs < endMs`). */
data class VideoAbLoop(
    val startMs: Long,
    val endMs: Long,
) {
    init {
        require(startMs >= 0L) { "A-B loop startMs must be >= 0" }
        require(endMs > startMs) { "A-B loop endMs must be > startMs" }
    }
}

/** Media load request targeting the local Rust media proxy or direct offline stream. */
data class VideoMediaRequest(
    val streamUrl: String,
    val title: String,
    val headers: Map<String, String> = emptyMap(),
    val startPositionMs: Long = 0L,
    val subtitles: List<VideoSubtitleTrack> = emptyList(),
    val introEndMs: Long? = null,
    val outroStartMs: Long? = null,
    val siteId: String = "",
    val streamId: String = "",
    val isHls: Boolean = false,
    val incognito: Boolean = false,
)

/** Playback lifecycle states emitted by platform video backends. */
enum class VideoPlaybackStatus {
    IDLE,
    BUFFERING,
    PLAYING,
    PAUSED,
    ENDED,
    ERROR,
}

/** Immutable snapshot of the active player state. Auto-play MUST NEVER enter fullscreen. */
data class VideoPlayerSnapshot(
    val status: VideoPlaybackStatus = VideoPlaybackStatus.IDLE,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val speed: Float = 1.0f,
    val volumePercent: Int = 100,
    val volumeBoostPercent: Int = 100,
    val muted: Boolean = false,
    val hardwareDecoding: Boolean = true,
    val activeSubtitleId: String? = null,
    val subtitles: List<VideoSubtitleTrack> = emptyList(),
    val subtitleStyle: VideoSubtitleStyle = VideoSubtitleStyle(),
    val abLoop: VideoAbLoop? = null,
    val detachedWindow: Boolean = false,
    val alwaysOnTop: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Cross-platform video playback port:
 * - Android: Media3 / ExoPlayer + `TextureView` + PiP + `LoudnessEnhancer`
 * - Windows: `libmpv` (`mpv-2.dll`) + D3D11VA + ASS/SRT + detached always-on-top mini window
 */
interface VideoPlayerPort : AutoCloseable {
    val snapshot: StateFlow<VideoPlayerSnapshot>

    suspend fun load(request: VideoMediaRequest)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun seekBy(deltaMs: Long)
    fun setSpeed(speed: Float)
    fun setVolume(volumePercent: Int, boostPercent: Int = 100)
    fun setMuted(muted: Boolean)
    fun selectSubtitle(trackId: String?)
    fun setSubtitleStyle(style: VideoSubtitleStyle)
    fun setAbLoop(loop: VideoAbLoop?)
    fun setHardwareDecoding(enabled: Boolean)
    fun setDetachedWindow(detached: Boolean)
    fun setAlwaysOnTop(alwaysOnTop: Boolean)
    fun stop()
    override fun close()
}
