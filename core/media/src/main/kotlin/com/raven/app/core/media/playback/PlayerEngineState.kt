package com.raven.app.core.media.playback

import androidx.media3.common.Player
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.flow.StateFlow

/**
 * A pending A point survives seeks. An active A-B range is inclusive at A, exclusive at B,
 * and requires at least one second between those points.
 */
data class VideoLoopRange(
    val startMs: Long = -1L,
    val endMs: Long = -1L,
) {
    val isActive: Boolean get() = startMs >= 0L && endMs >= startMs && endMs - startMs >= MIN_RANGE_MS
    val hasStart: Boolean get() = startMs >= 0L

    fun withStart(positionMs: Long): VideoLoopRange = VideoLoopRange(startMs = positionMs.coerceAtLeast(0L))

    fun withEnd(positionMs: Long): VideoLoopRange {
        return copy(endMs = positionMs).also { range ->
            require(range.isActive) { "B 点需要比 A 点至少晚 1 秒" }
        }
    }

    internal fun canPlay(seekable: Boolean, durationMs: Long): Boolean =
        seekable && isActive && (durationMs <= 0L || isValidFor(durationMs))

    fun isValidFor(durationMs: Long): Boolean =
        startMs < 0L || (durationMs > startMs && (endMs < 0L || (isActive && endMs <= durationMs)))

    fun contains(positionMs: Long): Boolean = !isActive || positionMs in startMs until endMs

    fun shouldRepeat(positionMs: Long, isPlaying: Boolean): Boolean =
        isActive && isPlaying && positionMs >= endMs

    companion object {
        const val MIN_RANGE_MS: Long = 1_000L
        val NONE: VideoLoopRange = VideoLoopRange()
    }
}

/** Lower-resolution fallback waiting for explicit user confirmation instead of silent auto-downgrade. */
data class PendingQualityDowngrade(
    val stream: VideoStream,
    val reason: String,
)

/** Immutable playback state projected to the player feature via [StateFlow]. */
data class PlayerEngineState(
    val isInitialized: Boolean = false,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val isBuffering: Boolean = false,
    val playbackState: Int = Player.STATE_IDLE,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val volumeBoostPercent: Int = PlayerVolumeBoost.MIN_PERCENT,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isVideoFrameReady: Boolean = false,
    val videoRecoveryGeneration: Long = 0L,
    val siteId: SiteId? = null,
    val mediaId: String? = null,
    val title: String = "",
    val sourceUrl: String = "",
    val currentStream: VideoStream? = null,
    val availableStreams: List<VideoStream> = emptyList(),
    val audioTracks: List<MediaTrackOption> = emptyList(),
    val subtitleTracks: List<MediaTrackOption> = emptyList(),
    val subtitlesEnabled: Boolean = false,
    val activeBufferPlan: BufferPlan? = null,
    val loopRange: VideoLoopRange = VideoLoopRange.NONE,
    val isOffline: Boolean = false,
    val offlineDownloadId: String? = null,
    val isLocal: Boolean = false,
    val hasRefreshedExpiredStream: Boolean = false,
    val autoDowngradeCount: Int = 0,
    val pendingDowngrade: PendingQualityDowngrade? = null,
    val lastNotice: String? = null,
    val errorMessage: String? = null,
    val errorCode: Int? = null,
    val externalSubtitleLabel: String? = null,
    val externalSubtitleSelected: Boolean = false,
) {
    val aspectRatio: Float?
        get() = if (videoWidth > 0 && videoHeight > 0) videoWidth.toFloat() / videoHeight.toFloat() else null

    val isEnded: Boolean get() = playbackState == Player.STATE_ENDED
}
