@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.media.cast.LanCastSource
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HttpClientAdapter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Coordinates one video session across the player host, PiP and background playback. */
class PlayerSessionController(
    context: Context,
    private val downloadCaches: DownloadCaches,
    private val linkSpeedEstimator: LinkSpeedEstimator,
    transportFactory: MediaTransportDataSourceFactory,
    private val seekPreviewHttp: HttpClientAdapter,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    clockMs: () -> Long = System::currentTimeMillis,
    isIncognito: (SiteId?) -> Boolean = { false },
) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(PlayerEngineState())
    private val sources = PlayerMediaSourceAssembler(appContext, downloadCaches, transportFactory)
    private val engine = VideoPlaybackEngine(
        appContext, _state, linkSpeedEstimator, clockMs, ::tryCompatibleStream, ::fallbackFromSubtitleMerge,
    )
    private val subtitles = PlayerSubtitleSession(
        PlayerSubtitleDocuments(appContext), dispatchers, _state, ::currentPlayer, ::loadGeneration, ::reloadForSubtitle,
        remote = RemoteSubtitleLoader(seekPreviewHttp, dispatchers),
    )
    private val recovery = PlayerStreamRecovery(_state, dispatchers, linkSpeedEstimator, ::loadGeneration, ::switchStream)
    private val media = PlayerSessionMedia(_state, engine, sources, subtitles, recovery, linkSpeedEstimator, isIncognito)

    val state: StateFlow<PlayerEngineState> = _state.asStateFlow()
    val externalSubtitle: StateFlow<PlayerExternalSubtitle?> = subtitles.externalSubtitle
    internal val backgroundPlayback: PlayerBackgroundPlayback get() = engine.backgroundPlayback

    fun currentPlayer(): ExoPlayer? = engine.player

    fun currentLanCastSource(siteId: SiteId?, mediaId: String?): LanCastSource? {
        val snapshot = state.value
        if (!snapshot.isInitialized || snapshot.siteId != siteId || snapshot.mediaId != mediaId) return null
        return media.selection?.castSource(snapshot)
    }

    fun beginBackgroundPlayback(
        sessionActivity: PendingIntent,
        title: String,
        artworkUrl: String,
        checkpointProgress: (force: Boolean) -> Unit = {},
    ): Boolean = engine.beginBackgroundPlayback(sessionActivity, title, artworkUrl, checkpointProgress)

    fun setPlaybackHostVisible(visible: Boolean) = backgroundPlayback.setHostVisible(visible)

    fun stopForAudio() = engine.stopForAudio()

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
        bandwidthKbps: Int = linkSpeedEstimator.estimateKbps(),
        title: String = "",
        artworkUrl: String = "",
    ): VideoStream = media.loadOnline(
        siteId, mediaId, sourceUrl, streams, preferredQuality, startPositionMs, autoPlay,
        streamCacheEnabled, seekCacheEnabled, bandwidthKbps, title, artworkUrl,
    )

    /** Attaches a site-declared subtitle once the stream is playing (best-effort, no-op if none). */
    suspend fun autoAttachSiteSubtitle() = subtitles.autoAttachSiteSubtitle()

    /** Warms cache metadata on IO before binding the player on main. */
    suspend fun loadOfflineAsync(
        siteId: SiteId,
        mediaId: String,
        sourceUrl: String,
        cacheKey: String,
        sourceRoot: String = "",
        qualityLabel: String = "",
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
        title: String = "",
        artworkUrl: String = "",
    ) {
        val hlsUri = withContext(dispatchers.io) { downloadCaches.hlsUri(cacheKey, sourceRoot) }
        withContext(dispatchers.main) {
            media.loadOffline(
                siteId, mediaId, sourceUrl, cacheKey, sourceRoot, qualityLabel, startPositionMs, autoPlay, title, artworkUrl, hlsUri,
            )
        }
    }

    fun loadOffline(
        siteId: SiteId,
        mediaId: String,
        sourceUrl: String,
        cacheKey: String,
        sourceRoot: String = "",
        qualityLabel: String = "",
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
        title: String = "",
        artworkUrl: String = "",
    ) = media.loadOffline(
        siteId, mediaId, sourceUrl, cacheKey, sourceRoot, qualityLabel, startPositionMs, autoPlay, title, artworkUrl,
        downloadCaches.hlsUri(cacheKey, sourceRoot),
    )

    fun loadLocalFile(
        siteId: SiteId,
        mediaId: String,
        filePath: String,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
        title: String = "",
        artworkUrl: String = "",
    ) = media.loadLocalFile(siteId, mediaId, filePath, startPositionMs, autoPlay, title, artworkUrl)

    fun switchStream(stream: VideoStream, preservePosition: Boolean = true, notice: String? = null): Unit =
        media.switchStream(stream, preservePosition, notice)

    /** Applies a policy-driven quality downgrade and records it for the player HUD. */
    fun applyStallDowngrade(stream: VideoStream) {
        media.switchStream(stream, preservePosition = true, notice = AUTO_DOWNGRADE_NOTICE)
        _state.update { it.copy(autoDowngradeCount = it.autoDowngradeCount + 1) }
        engine.syncSnapshot()
    }

    suspend fun refreshExpiredStream(refresher: suspend () -> List<VideoStream>): Boolean = recovery.refresh(refresher)

    fun play() = engine.play()
    fun pause() = engine.pause()
    fun togglePlayPause() = engine.togglePlayPause()
    fun seekTo(positionMs: Long) = engine.seekTo(positionMs)
    fun seekBy(deltaMs: Long) = engine.seekBy(deltaMs)
    fun setPlaybackSpeed(speed: Float) = engine.setPlaybackSpeed(speed)
    fun setVolumeBoostPercent(percent: Int) = engine.setVolumeBoostPercent(percent)
    fun setRepeatMode(repeatOne: Boolean) = engine.setRepeatMode(repeatOne)
    fun playbackDiagnostics(): PlayerPlaybackDiagnostics? = engine.diagnostics()

    fun setLoopStart(positionMs: Long = currentPositionMs()): VideoLoopRange = engine.loop.setLoopStart(positionMs)
    fun setLoopEnd(positionMs: Long = currentPositionMs()): VideoLoopRange = engine.loop.setLoopEnd(positionMs)
    fun clearLoop() = engine.loop.clearLoop()
    fun playLoop(range: VideoLoopRange): Boolean = engine.loop.playLoop(range)
    fun evaluateLoopTick(): Boolean = engine.loop.evaluateLoopTick()
    fun evaluateStallTick(): VideoStream? = engine.evaluateStallTick()

    fun openSeekPreview(siteId: SiteId): SeekPreviewController = SeekPreviewController(
        context = appContext,
        http = seekPreviewHttp,
        siteId = siteId,
        localDecoder = tryMediaOperation("SeekPreview", "Could not open local seek preview") {
            media.selection?.seekPreview(downloadCaches, dispatchers, _state.value.isOffline)
        },
        dispatchers = dispatchers,
    )

    fun clearNotice() = _state.update { it.copy(lastNotice = null) }

    fun clearPlaybackError() = _state.update { it.copy(errorMessage = null, errorCode = null) }

    fun currentPositionMs(): Long = engine.currentPositionMs()

    fun syncSnapshot(clearError: Boolean = false) = engine.syncSnapshot(clearError)

    fun release() {
        media.invalidateLoads()
        engine.release(sources::close)
        media.clearSelection()
        subtitles.release()
        engine.stallTracker.reset()
        _state.value = PlayerEngineState()
    }

    fun selectAudioTrack(groupIndex: Int, trackIndex: Int) = engine.selectAudioTrack(groupIndex, trackIndex)
    fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int) = subtitles.selectSubtitleTrack(groupIndex, trackIndex)
    fun disableSubtitles() = subtitles.disableSubtitles()
    fun selectExternalSubtitle() = subtitles.selectExternalSubtitle()

    suspend fun loadExternalSubtitle(
        siteId: SiteId,
        mediaId: String,
        uri: Uri? = null,
        remember: Boolean = true,
    ): ExternalSubtitleLoadResult = subtitles.load(siteId, mediaId, uri, remember)

    suspend fun removeExternalSubtitle(siteId: SiteId, mediaId: String, forget: Boolean) =
        subtitles.remove(siteId, mediaId, forget)

    private fun loadGeneration(): Long = media.generation
    private fun tryCompatibleStream(reason: String): Boolean = recovery.tryCompatibleStream(reason)
    private fun fallbackFromSubtitleMerge(): Boolean = subtitles.fallbackFromMerge()
    private fun reloadForSubtitle(): Boolean = media.reloadForSubtitle()

    companion object {
        const val MIN_SPEED: Float = 0.25f
        const val MAX_SPEED: Float = 4.0f
        const val MIN_PIP_RATIO: Float = 1f / 2.39f
        const val MAX_PIP_RATIO: Float = 2.39f
        const val NO_VIDEO_FRAME_WATCHDOG_MS: Long = 3_500L
        const val AUTO_DOWNGRADE_NOTICE: String = "网络波动，已自动降低清晰度"

        fun cacheKey(siteId: SiteId, mediaId: String, quality: String): String = "${siteId.value}:$mediaId:$quality"

        fun isDecoderErrorCode(errorCode: Int): Boolean = isVideoDecoderError(errorCode)

        fun pickCompatibleFallbackStream(
            available: List<VideoStream>,
            current: VideoStream,
            attemptedUrls: Set<String> = emptySet(),
        ): VideoStream? = chooseCompatibleFallbackStream(available, current, attemptedUrls)

        /** Aspect ratio clamped to the range Android accepts for PiP. */
        fun computePipAspectRatio(width: Int, height: Int): Pair<Int, Int>? {
            if (width <= 0 || height <= 0) return null
            val raw = width.toFloat() / height.toFloat()
            val clamped = raw.coerceIn(MIN_PIP_RATIO, MAX_PIP_RATIO)
            val numerator = (clamped * 1_000f).roundToInt().coerceIn(419, 2_390)
            return numerator to 1_000
        }
    }
}
