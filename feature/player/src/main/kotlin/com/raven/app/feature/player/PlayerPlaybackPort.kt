package com.raven.app.feature.player

import android.net.Uri
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.media.cast.LanCastSource
import com.raven.app.core.media.playback.ExternalSubtitleLoadResult
import com.raven.app.core.media.playback.PlayerEngineState
import com.raven.app.core.media.playback.PlayerExternalSubtitle
import com.raven.app.core.media.playback.PlayerPlaybackDiagnostics
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.playback.SeekPreviewController
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Abstraction over [PlayerSessionController] enabling pure-JVM unit tests of [PlayerViewModel]
 * while delegating 1-to-1 to Media3 [PlayerSessionController] in production.
 */
interface PlayerPlaybackPort : PlayerTrackPlayback {
    val state: StateFlow<PlayerEngineState>

    fun currentPlayer(): ExoPlayer?

    fun currentLanCastSource(siteId: SiteId?, mediaId: String?): LanCastSource? = null

    fun loadOnline(
        siteId: SiteId,
        mediaId: String,
        sourceUrl: String,
        streams: List<VideoStream>,
        preferredQuality: String,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
        streamCacheEnabled: Boolean = false,
        seekCacheEnabled: Boolean = true,
    ): VideoStream

    fun loadOffline(
        siteId: SiteId,
        mediaId: String,
        sourceUrl: String,
        cacheKey: String,
        sourceRoot: String = "",
        qualityLabel: String = "",
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
    )

    fun loadLocalFile(
        siteId: SiteId,
        mediaId: String,
        filePath: String,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
    )

    fun switchStream(
        stream: VideoStream,
        preservePosition: Boolean = true,
        notice: String? = null,
    )

    /** Applies a stall-driven quality downgrade (optionally shown as a notice) and reports it. */
    fun applyStallDowngrade(stream: VideoStream) {
        switchStream(stream, preservePosition = true, notice = "网络波动，已自动降低清晰度")
    }

    suspend fun refreshExpiredStream(refresher: suspend () -> List<VideoStream>): Boolean

    /** Attaches a site-declared subtitle once the stream is playing (best-effort no-op if none). */
    suspend fun autoAttachSiteSubtitle() {}

    fun play()

    fun pause()

    fun togglePlayPause()

    fun seekTo(positionMs: Long)

    fun seekBy(deltaMs: Long)

    fun setPlaybackSpeed(speed: Float)

    fun setVolumeBoostPercent(percent: Int) {}

    /** Session-level single-item loop; engine repeats the current video instead of ending. */
    fun setRepeatMode(repeatOne: Boolean) {}

    /** Live decode statistics for the diagnostics HUD, or null when no player is attached. */
    fun playbackDiagnostics(): PlayerPlaybackDiagnostics? = null

    fun setLoopStart(positionMs: Long = currentPositionMs()): VideoLoopRange

    fun setLoopEnd(positionMs: Long = currentPositionMs()): VideoLoopRange

    fun clearLoop()

    fun playLoop(range: VideoLoopRange): Boolean {
        val engine = state.value
        if (!engine.isInitialized || !range.isActive || (engine.durationMs > 0L && !range.isValidFor(engine.durationMs))) {
            return false
        }
        setLoopStart(range.startMs)
        setLoopEnd(range.endMs)
        seekTo(range.startMs)
        play()
        return true
    }

    fun evaluateLoopTick(): Boolean

    fun evaluateStallTick(): VideoStream?

    fun pipAspectRatioPair(): Pair<Int, Int>?

    fun openSeekPreview(siteId: SiteId): SeekPreviewController?

    fun clearNotice()

    fun currentPositionMs(): Long

    fun syncSnapshot(clearError: Boolean = false)

    /** Drops a stale playback error so a retry can show its own loading state. */
    fun clearPlaybackError()

    fun release()
}

/** Track and local subtitle controls for the active playback session. */
interface PlayerTrackPlayback {
    fun selectAudioTrack(groupIndex: Int, trackIndex: Int)

    fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int)

    fun disableSubtitles()

    val externalSubtitle: StateFlow<PlayerExternalSubtitle?> get() = emptyExternalSubtitle

    suspend fun loadExternalSubtitle(siteId: SiteId, mediaId: String, uri: Uri?, remember: Boolean): ExternalSubtitleLoadResult =
        ExternalSubtitleLoadResult.IGNORE

    suspend fun removeExternalSubtitle(siteId: SiteId, mediaId: String, forget: Boolean) = Unit

    fun selectExternalSubtitle() = Unit
}

private val emptyExternalSubtitle: StateFlow<PlayerExternalSubtitle?> = MutableStateFlow(null)

internal class Media3PlayerTrackPlayback(
    private val controller: PlayerSessionController,
) : PlayerTrackPlayback {
    override fun selectAudioTrack(groupIndex: Int, trackIndex: Int) =
        controller.selectAudioTrack(groupIndex, trackIndex)

    override fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int) =
        controller.selectSubtitleTrack(groupIndex, trackIndex)

    override fun disableSubtitles() = controller.disableSubtitles()

    override val externalSubtitle: StateFlow<PlayerExternalSubtitle?> get() = controller.externalSubtitle

    override suspend fun loadExternalSubtitle(siteId: SiteId, mediaId: String, uri: Uri?, remember: Boolean) =
        controller.loadExternalSubtitle(siteId, mediaId, uri, remember)

    override suspend fun removeExternalSubtitle(siteId: SiteId, mediaId: String, forget: Boolean) =
        controller.removeExternalSubtitle(siteId, mediaId, forget)

    override fun selectExternalSubtitle() = controller.selectExternalSubtitle()
}
