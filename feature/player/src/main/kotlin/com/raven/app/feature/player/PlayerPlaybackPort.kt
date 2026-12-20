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
import com.raven.app.core.media.playback.loadExternalSubtitle
import com.raven.app.core.media.playback.clearLoop
import com.raven.app.core.media.playback.disableSubtitles
import com.raven.app.core.media.playback.evaluateLoopTick
import com.raven.app.core.media.playback.evaluateStallTick
import com.raven.app.core.media.playback.pause
import com.raven.app.core.media.playback.play
import com.raven.app.core.media.playback.playLoop
import com.raven.app.core.media.playback.playbackDiagnostics
import com.raven.app.core.media.playback.removeExternalSubtitle
import com.raven.app.core.media.playback.seekBy
import com.raven.app.core.media.playback.seekTo
import com.raven.app.core.media.playback.selectAudioTrack
import com.raven.app.core.media.playback.selectExternalSubtitle
import com.raven.app.core.media.playback.selectSubtitleTrack
import com.raven.app.core.media.playback.setLoopEnd
import com.raven.app.core.media.playback.setLoopStart
import com.raven.app.core.media.playback.setPlaybackSpeed
import com.raven.app.core.media.playback.setRepeatMode
import com.raven.app.core.media.playback.setVolumeBoostPercent
import com.raven.app.core.media.playback.togglePlayPause

/**
 * Abstraction over [PlayerSessionController] enabling pure-JVM unit tests of [PlayerViewModel]
 * while delegating 1-to-1 to Media3 [PlayerSessionController] in production.
 *
 * Composed from [PlayerPlaybackSession] (engine snapshot + load/switch/release),
 * [PlayerPlaybackTransport] (transport controls), [PlayerLoopControl] (A-B loop) and
 * [PlayerTrackPlayback] (audio/subtitle tracks); call sites keep using this single type.
 */
interface PlayerPlaybackPort :
    PlayerPlaybackSession,
    PlayerPlaybackTransport,
    PlayerLoopControl,
    PlayerTrackPlayback {

    /** Convenience overloads that need both the transport and the loop capabilities. */
    fun setLoopStart(): VideoLoopRange = setLoopStart(currentPositionMs())

    fun setLoopEnd(): VideoLoopRange = setLoopEnd(currentPositionMs())

    override fun playLoop(range: VideoLoopRange): Boolean {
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
}

/** Engine snapshot plus the load / switch / release lifecycle of the playback session. */
interface PlayerPlaybackSession {
    val state: StateFlow<PlayerEngineState>

    fun currentPlayer(): ExoPlayer?

    fun currentLanCastSource(siteId: SiteId?, mediaId: String?): LanCastSource? = null

    fun expandStreams(snapshot: PlayerEngineState, streams: List<VideoStream>): Boolean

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

    /** Applies a user-confirmed stall quality downgrade (optionally shown as a notice) and reports it. */
    fun applyStallDowngrade(stream: VideoStream) {
        val label = stream.label.ifBlank { stream.quality }
        val notice = if (label.isNotBlank()) "已降低清晰度至 $label" else "已降低清晰度"
        switchStream(stream, preservePosition = true, notice = notice)
    }

    suspend fun refreshExpiredStream(refresher: suspend () -> List<VideoStream>): Boolean

    /** Attaches a site-declared subtitle once the stream is playing (best-effort no-op if none). */
    suspend fun autoAttachSiteSubtitle() {}

    /** Live decode statistics for the diagnostics HUD, or null when no player is attached. */
    fun playbackDiagnostics(): PlayerPlaybackDiagnostics? = null

    fun evaluateStallTick(): VideoStream?

    fun clearPendingDowngrade() {}

    fun pipAspectRatioPair(): Pair<Int, Int>?

    fun openSeekPreview(siteId: SiteId): SeekPreviewController?

    fun syncSnapshot(clearError: Boolean = false)

    /** Drops a stale playback error so a retry can show its own loading state. */
    fun clearPlaybackError()

    fun release()
}

/** Transport controls: play state, seeking, speed, volume boost and transient notices. */
interface PlayerPlaybackTransport {
    fun play()

    fun pause()

    fun togglePlayPause()

    fun seekTo(positionMs: Long)

    fun seekPrecisely(positionMs: Long) = seekTo(positionMs)

    fun seekBy(deltaMs: Long)

    fun setPlaybackSpeed(speed: Float)

    fun setVolumeBoostPercent(percent: Int) {}

    /** Session-level single-item loop; engine repeats the current video instead of ending. */
    fun setRepeatMode(repeatOne: Boolean) {}

    fun currentPositionMs(): Long

    fun clearNotice()
}

/** A-B loop: start / end markers, single-shot playback and tick evaluation. */
interface PlayerLoopControl {
    fun setLoopStart(positionMs: Long): VideoLoopRange

    fun setLoopEnd(positionMs: Long): VideoLoopRange

    fun clearLoop()

    /** Single-shot loop playback; the cross-capability default lives on [PlayerPlaybackPort]. */
    fun playLoop(range: VideoLoopRange): Boolean

    fun evaluateLoopTick(): Boolean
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
