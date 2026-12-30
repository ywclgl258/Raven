@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.net.Uri
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Binds online, cached and local video sources to the existing ExoPlayer. */
internal class PlayerSessionMedia(
    private val state: MutableStateFlow<PlayerEngineState>,
    private val engine: VideoPlaybackEngine,
    private val sources: PlayerMediaSourceAssembler,
    private val subtitles: PlayerSubtitleSession,
    private val recovery: PlayerStreamRecovery,
    private val linkSpeedEstimator: LinkSpeedEstimator,
    private val isIncognito: (SiteId?) -> Boolean,
) {
    var selection: PlayerSourceSelection? = null
        private set
    @Volatile
    var generation: Long = 0L
        private set

    fun loadOnline(request: OnlineMediaRequest): VideoStream {
        require(request.streams.isNotEmpty()) { "没有可播放的视频流" }
        val bandwidthKbps = request.bandwidthKbps ?: linkSpeedEstimator.estimateKbps()
        val chosen = StreamSelector.pick(request.streams, request.preferredQuality, bandwidthKbps)
        invalidateLoads()
        val isNewMedia = state.value.siteId != request.siteId || state.value.mediaId != request.mediaId
        if (isNewMedia) resetForNewMedia()
        subtitles.allowMerge()
        recovery.recordSelection(chosen)

        val incognito = isIncognito(request.siteId)
        val selected = PlayerSourceSelection(
            request.siteId, request.mediaId, chosen, request.title, request.artworkUrl,
            streamCacheEnabled = request.streamCacheEnabled && !incognito,
            seekCacheEnabled = request.seekCacheEnabled && !incognito,
        )
        selection = selected
        val plan = BufferPlanner.planFor(chosen, bandwidthKbps)
        val exo = engine.ensurePlayer(state.value.playbackSpeed)
        replace(exo, selected, request.startPositionMs, request.autoPlay && engine.backgroundPlayback.hostVisible, incognito)
        val refreshWasUsed = recovery.invalidateRefresh()
        state.update {
            it.copy(
                isInitialized = true,
                siteId = request.siteId,
                mediaId = request.mediaId,
                title = request.title.ifBlank { if (isNewMedia) "" else it.title },
                sourceUrl = request.sourceUrl,
                currentStream = chosen,
                availableStreams = request.streams,
                videoWidth = if (isNewMedia) 0 else it.videoWidth,
                videoHeight = if (isNewMedia) 0 else it.videoHeight,
                audioTracks = if (isNewMedia) emptyList() else it.audioTracks,
                subtitleTracks = if (isNewMedia) emptyList() else it.subtitleTracks,
                subtitlesEnabled = if (isNewMedia) false else it.subtitlesEnabled,
                activeBufferPlan = plan,
                isOffline = false,
                offlineDownloadId = null,
                isLocal = false,
                loopRange = if (isNewMedia) VideoLoopRange.NONE else it.loopRange,
                hasRefreshedExpiredStream = !isNewMedia && refreshWasUsed,
                autoDowngradeCount = if (isNewMedia) 0 else it.autoDowngradeCount,
                pendingDowngrade = null,
                errorMessage = null,
                errorCode = null,
                lastNotice = null,
            )
        }
        engine.syncSnapshot()
        return chosen
    }

    fun loadOffline(request: OfflineMediaRequest) {
        invalidateLoads()
        resetForNewMedia()
        val effectiveUri = request.hlsUri ?: request.sourceUrl.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: "https://raven.local/offline"
        val label = request.qualityLabel.ifBlank { request.cacheKey.substringAfterLast(':') }
        val stream = VideoStream(quality = label, label = label, url = effectiveUri, isHls = request.hlsUri != null)
        val selected = PlayerSourceSelection(
            request.siteId, request.mediaId, stream, request.title, request.artworkUrl,
            download = PlayerSourceSelection.Download(request.cacheKey, request.sourceRoot),
        )
        playFromDisk(selected, request.sourceUrl, request.startPositionMs, request.autoPlay)
    }

    fun loadLocalFile(
        siteId: SiteId,
        mediaId: String,
        filePath: String,
        startPositionMs: Long,
        autoPlay: Boolean,
        title: String,
        artworkUrl: String,
    ) {
        val file = File(filePath)
        require(file.isFile && file.canRead()) { "本地视频文件不可用：$filePath" }
        invalidateLoads()
        resetForNewMedia()
        val stream = VideoStream(quality = "local", label = "本地视频", url = Uri.fromFile(file).toString())
        val selected = PlayerSourceSelection(siteId, mediaId, stream, title, artworkUrl, localFile = file.absoluteFile)
        playFromDisk(selected, stream.url, startPositionMs, autoPlay)
    }

    fun switchStream(stream: VideoStream, preservePosition: Boolean, notice: String?) {
        val snapshot = state.value
        val current = selection ?: return
        val siteId = snapshot.siteId ?: return
        if (snapshot.mediaId == null || snapshot.isOffline || snapshot.isLocal) return

        val player = engine.player
        val resumePos = if (preservePosition) (player?.currentPosition ?: snapshot.positionMs).coerceAtLeast(0L) else 0L
        val wasPlaying = player?.playWhenReady ?: snapshot.isPlaying
        val speed = player?.playbackParameters?.speed ?: snapshot.playbackSpeed
        recovery.recordSelection(stream)
        subtitles.allowMerge()
        val selected = current.copy(stream = stream)
        selection = selected

        val incognito = isIncognito(siteId)
        val plan = BufferPlanner.planFor(stream, linkSpeedEstimator.estimateKbps())
        val exo = engine.ensurePlayer(speed)
        replace(exo, selected, resumePos, wasPlaying, incognito)
        state.update {
            it.copy(
                currentStream = stream,
                activeBufferPlan = plan,
                pendingDowngrade = null,
                errorMessage = null,
                errorCode = null,
                lastNotice = notice,
            )
        }
        engine.syncSnapshot()
    }

    fun reloadForSubtitle(): Boolean {
        val exo = engine.player ?: return false
        val selected = selection ?: return false
        val snapshot = state.value
        if (snapshot.siteId == null || snapshot.mediaId == null || snapshot.currentStream == null) return false
        val shouldPlay = exo.playWhenReady && exo.playbackState != Player.STATE_ENDED
        val incognito = !snapshot.isOffline && !snapshot.isLocal && isIncognito(selected.siteId)
        replace(exo, selected, exo.currentPosition, shouldPlay, incognito)
        engine.syncSnapshot()
        return true
    }

    fun invalidateLoads() {
        generation++
    }

    fun clearSelection() {
        selection = null
        recovery.invalidateRefresh()
    }

    private fun playFromDisk(selected: PlayerSourceSelection, sourceUrl: String, positionMs: Long, autoPlay: Boolean) {
        selection = selected
        val exo = engine.ensurePlayer(state.value.playbackSpeed)
        replace(exo, selected, positionMs, autoPlay && engine.backgroundPlayback.hostVisible, incognito = false)
        recovery.invalidateRefresh()
        state.update {
            it.copy(
                isInitialized = true,
                siteId = selected.siteId,
                mediaId = selected.mediaId,
                title = selected.title,
                sourceUrl = sourceUrl,
                currentStream = selected.stream,
                availableStreams = listOf(selected.stream),
                videoWidth = 0,
                videoHeight = 0,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                subtitlesEnabled = false,
                activeBufferPlan = BufferPlanner.STANDARD_720P_PLAN,
                loopRange = VideoLoopRange.NONE,
                isOffline = true,
                offlineDownloadId = selected.download?.key,
                isLocal = selected.localFile != null,
                hasRefreshedExpiredStream = false,
                autoDowngradeCount = 0,
                pendingDowngrade = null,
                errorMessage = null,
                errorCode = null,
                lastNotice = null,
            )
        }
        engine.syncSnapshot()
    }

    private fun resetForNewMedia() {
        engine.backgroundPlayback.stop()
        engine.stallTracker.reset()
        engine.loop.clearLoop()
        subtitles.reset()
        state.update { it.copy(durationMs = 0L) }
        recovery.reset()
    }

    private fun replace(
        exo: ExoPlayer,
        selected: PlayerSourceSelection,
        positionMs: Long,
        playWhenReady: Boolean,
        incognito: Boolean,
    ) {
        val source = selected.assemble(sources, incognito)
        engine.loop.cancelLoopBoundary()
        engine.presentation.reset()
        exo.setMediaSource(sources.withSubtitle(source, subtitles.documentForMerge), positionMs.coerceAtLeast(0L))
        exo.playWhenReady = playWhenReady
        exo.prepare()
        engine.loop.scheduleLoopBoundary()
    }
}
