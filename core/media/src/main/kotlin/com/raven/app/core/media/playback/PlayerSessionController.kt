@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.app.PendingIntent
import android.content.Context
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
    private val recovery = PlayerStreamRecovery(_state, dispatchers, ::loadGeneration, ::switchStream)
    internal val engine = VideoPlaybackEngine(
        appContext, _state, linkSpeedEstimator, clockMs, ::tryCompatibleStream, ::fallbackFromSubtitleMerge,
        suggestDowngrade = recovery::suggestLowerStream,
    )
    internal val subtitles = PlayerSubtitleSession(
        PlayerSubtitleDocuments(appContext), dispatchers, _state, ::currentPlayer, ::loadGeneration, ::reloadForSubtitle,
        remote = RemoteSubtitleLoader(seekPreviewHttp, dispatchers),
    )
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

    fun loadOnline(request: OnlineMediaRequest): VideoStream = media.loadOnline(
        request.copy(bandwidthKbps = request.bandwidthKbps ?: linkSpeedEstimator.estimateKbps()),
    )

    /** A late discovery must not replace a refreshed catalog or restart the selected media. */
    fun expandStreams(snapshot: PlayerEngineState, streams: List<VideoStream>): Boolean =
        _state.compareAndSet(snapshot, snapshot.copy(availableStreams = streams))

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
                OfflineMediaRequest(
                    siteId = siteId,
                    mediaId = mediaId,
                    sourceUrl = sourceUrl,
                    cacheKey = cacheKey,
                    sourceRoot = sourceRoot,
                    qualityLabel = qualityLabel,
                    startPositionMs = startPositionMs,
                    autoPlay = autoPlay,
                    title = title,
                    artworkUrl = artworkUrl,
                    hlsUri = hlsUri,
                ),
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
        OfflineMediaRequest(
            siteId = siteId,
            mediaId = mediaId,
            sourceUrl = sourceUrl,
            cacheKey = cacheKey,
            sourceRoot = sourceRoot,
            qualityLabel = qualityLabel,
            startPositionMs = startPositionMs,
            autoPlay = autoPlay,
            title = title,
            artworkUrl = artworkUrl,
            hlsUri = downloadCaches.hlsUri(cacheKey, sourceRoot),
        ),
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

    /** Applies a user-confirmed stall quality downgrade and records it for the player HUD. */
    fun applyStallDowngrade(stream: VideoStream) {
        engine.stallTracker.recordDowngrade()
        val label = stream.label.ifBlank { stream.quality }
        val notice = if (label.isNotBlank()) "已降低清晰度至 $label" else CONFIRMED_DOWNGRADE_NOTICE
        media.switchStream(stream, preservePosition = true, notice = notice)
        _state.update { it.copy(autoDowngradeCount = it.autoDowngradeCount + 1) }
        engine.syncSnapshot()
    }

    suspend fun refreshExpiredStream(refresher: suspend () -> List<VideoStream>): Boolean = recovery.refresh(refresher)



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

    fun clearPendingDowngrade() = _state.update { it.copy(pendingDowngrade = null) }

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
        const val CONFIRMED_DOWNGRADE_NOTICE: String = "已降低清晰度"

        fun cacheKey(siteId: SiteId, mediaId: String, quality: String): String = "${siteId.value}:$mediaId:$quality"

        fun isDecoderErrorCode(errorCode: Int): Boolean = playbackFailurePlan(errorCode).problem == PlaybackProblem.DECODER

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
