package com.raven.app.feature.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.media.cast.LanCastSource
import com.raven.app.core.media.playback.OnlineMediaRequest
import com.raven.app.core.media.playback.PlayerEngineState
import com.raven.app.core.media.playback.PlayerPlaybackDiagnostics
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.playback.SeekPreviewController
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.flow.StateFlow
import com.raven.app.core.media.playback.evaluateLoopTick
import com.raven.app.core.media.playback.evaluateStallTick
import com.raven.app.core.media.playback.pause
import com.raven.app.core.media.playback.playLoop
import com.raven.app.core.media.playback.playbackDiagnostics
import com.raven.app.core.media.playback.setLoopEnd
import com.raven.app.core.media.playback.setLoopStart
import com.raven.app.core.media.playback.setPlaybackSpeed
import com.raven.app.core.media.playback.clearLoop
import com.raven.app.core.media.playback.play
import com.raven.app.core.media.playback.seekBy
import com.raven.app.core.media.playback.seekTo
import com.raven.app.core.media.playback.setRepeatMode
import com.raven.app.core.media.playback.setVolumeBoostPercent
import com.raven.app.core.media.playback.togglePlayPause

/** 1-to-1 Media3 delegation for [PlayerPlaybackSession]. */
@OptIn(UnstableApi::class)
internal class Media3PlayerPlaybackSession(
    private val controller: PlayerSessionController,
) : PlayerPlaybackSession {
    override val state: StateFlow<PlayerEngineState> get() = controller.state

    override fun currentPlayer(): ExoPlayer? = controller.currentPlayer()

    override fun currentLanCastSource(siteId: SiteId?, mediaId: String?): LanCastSource? =
        controller.currentLanCastSource(siteId, mediaId)

    override fun expandStreams(snapshot: PlayerEngineState, streams: List<VideoStream>) =
        controller.expandStreams(snapshot, streams)

    override fun loadOnline(
        siteId: SiteId,
        mediaId: String,
        sourceUrl: String,
        streams: List<VideoStream>,
        preferredQuality: String,
        startPositionMs: Long,
        autoPlay: Boolean,
        streamCacheEnabled: Boolean,
        seekCacheEnabled: Boolean,
    ): VideoStream = controller.loadOnline(
        OnlineMediaRequest(
            siteId = siteId,
            mediaId = mediaId,
            sourceUrl = sourceUrl,
            streams = streams,
            preferredQuality = preferredQuality,
            startPositionMs = startPositionMs,
            autoPlay = autoPlay,
            streamCacheEnabled = streamCacheEnabled,
            seekCacheEnabled = seekCacheEnabled,
        ),
    )

    override fun loadOffline(
        siteId: SiteId,
        mediaId: String,
        sourceUrl: String,
        cacheKey: String,
        sourceRoot: String,
        qualityLabel: String,
        startPositionMs: Long,
        autoPlay: Boolean,
    ) = controller.loadOffline(
        siteId = siteId,
        mediaId = mediaId,
        sourceUrl = sourceUrl,
        cacheKey = cacheKey,
        sourceRoot = sourceRoot,
        qualityLabel = qualityLabel,
        startPositionMs = startPositionMs,
        autoPlay = autoPlay,
    )

    override fun loadLocalFile(
        siteId: SiteId,
        mediaId: String,
        filePath: String,
        startPositionMs: Long,
        autoPlay: Boolean,
    ) = controller.loadLocalFile(
        siteId = siteId,
        mediaId = mediaId,
        filePath = filePath,
        startPositionMs = startPositionMs,
        autoPlay = autoPlay,
    )

    override fun switchStream(stream: VideoStream, preservePosition: Boolean, notice: String?) =
        controller.switchStream(stream, preservePosition, notice)

    override fun applyStallDowngrade(stream: VideoStream) = controller.applyStallDowngrade(stream)

    override suspend fun refreshExpiredStream(refresher: suspend () -> List<VideoStream>): Boolean =
        controller.refreshExpiredStream(refresher)

    override suspend fun autoAttachSiteSubtitle() = controller.autoAttachSiteSubtitle()

    override fun playbackDiagnostics(): PlayerPlaybackDiagnostics? = controller.playbackDiagnostics()

    override fun evaluateStallTick(): VideoStream? = controller.evaluateStallTick()

    override fun clearPendingDowngrade() = controller.clearPendingDowngrade()

    override fun pipAspectRatioPair(): Pair<Int, Int>? {
        val snapshot = controller.state.value
        return PlayerSessionController.computePipAspectRatio(snapshot.videoWidth, snapshot.videoHeight)
    }

    override fun openSeekPreview(siteId: SiteId): SeekPreviewController = controller.openSeekPreview(siteId)

    override fun syncSnapshot(clearError: Boolean) = controller.syncSnapshot(clearError)

    override fun clearPlaybackError() = controller.clearPlaybackError()

    override fun release() = controller.release()
}

/** 1-to-1 Media3 delegation for [PlayerPlaybackTransport]. */
@OptIn(UnstableApi::class)
internal class Media3PlayerPlaybackTransport(
    private val controller: PlayerSessionController,
) : PlayerPlaybackTransport {
    override fun play() = controller.play()

    override fun pause() = controller.pause()

    override fun togglePlayPause() = controller.togglePlayPause()

    override fun seekTo(positionMs: Long) = controller.seekTo(positionMs)
    override fun seekPrecisely(positionMs: Long) = controller.seekTo(positionMs, exact = true)

    override fun seekBy(deltaMs: Long) = controller.seekBy(deltaMs)

    override fun setPlaybackSpeed(speed: Float) = controller.setPlaybackSpeed(speed)

    override fun setVolumeBoostPercent(percent: Int) = controller.setVolumeBoostPercent(percent)

    override fun setRepeatMode(repeatOne: Boolean) = controller.setRepeatMode(repeatOne)

    override fun currentPositionMs(): Long = controller.currentPositionMs()

    override fun clearNotice() = controller.clearNotice()
}

/** 1-to-1 Media3 delegation for [PlayerLoopControl]. */
@OptIn(UnstableApi::class)
internal class Media3PlayerLoopControl(
    private val controller: PlayerSessionController,
) : PlayerLoopControl {
    override fun setLoopStart(positionMs: Long): VideoLoopRange = controller.setLoopStart(positionMs)

    override fun setLoopEnd(positionMs: Long): VideoLoopRange = controller.setLoopEnd(positionMs)

    override fun clearLoop() = controller.clearLoop()

    override fun playLoop(range: VideoLoopRange): Boolean = controller.playLoop(range)

    override fun evaluateLoopTick(): Boolean = controller.evaluateLoopTick()
}
