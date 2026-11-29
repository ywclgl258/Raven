@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.cast.LanCastSource
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HttpClientAdapter
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Owns one ExoPlayer and its playback state across video, PiP, and background audio.
 * Media sources and track selection are delegated to their playback collaborators.
 */
class PlayerSessionController(
    context: Context,
    private val downloadCaches: DownloadCaches,
    private val linkSpeedEstimator: LinkSpeedEstimator,
    transportFactory: MediaTransportDataSourceFactory,
    private val seekPreviewHttp: HttpClientAdapter,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val appContext = context.applicationContext
    private val sources = PlayerMediaSourceAssembler(appContext, downloadCaches, transportFactory)
    internal val backgroundPlayback = PlayerBackgroundPlayback(appContext)
    private val stallTracker = StallTracker(clockMs)

    private var player: ExoPlayer? = null
    private var activeCacheKey: String? = null
    private var activeSourceRoot: String = ""
    private var activeLocalFilePath: String? = null
    private var activeTitle: String = ""
    private var activeArtworkUrl: String = ""
    private var activeStreamCacheEnabled: Boolean = false
    private var activeSeekCacheEnabled: Boolean = true
    private val attemptedFallbackUrls = LinkedHashSet<String>()
    @Volatile
    private var loadGeneration: Long = 0L

    private val _state = MutableStateFlow(PlayerEngineState())
    val state: StateFlow<PlayerEngineState> = _state.asStateFlow()

    private val presentation = PlayerVideoPresentation(_state, clockMs, ::tryFallbackToCompatibleStream)
    private val playerListener = PlayerEngineListener(
        state = _state,
        player = { player },
        presentation = presentation,
        stallTracker = stallTracker,
        clockMs = clockMs,
        syncSnapshot = ::syncSnapshot,
        fallback = ::tryFallbackToCompatibleStream,
    )

    fun currentPlayer(): ExoPlayer? = player

    fun currentLanCastSource(siteId: SiteId?, mediaId: String?): LanCastSource? {
        val snapshot = state.value
        if (!snapshot.isInitialized || snapshot.siteId != siteId || snapshot.mediaId != mediaId) return null
        val stream = snapshot.currentStream ?: return null
        return when {
            snapshot.isLocal -> activeLocalFilePath?.let { LanCastSource.LocalFile(it, stream.mimeTypeHint) }
            snapshot.isOffline -> activeCacheKey?.let {
                LanCastSource.Cached(it, activeSourceRoot, stream.mimeTypeHint)
            }
            else -> LanCastSource.Remote(stream.url, siteId, stream.headers, stream.isHls, stream.mimeTypeHint)
        }
    }

    fun beginBackgroundPlayback(
        sessionActivity: PendingIntent,
        title: String,
        artworkUrl: String,
    ): Boolean {
        val exo = player ?: return false
        return backgroundPlayback.start(exo, _state.value.isOffline, sessionActivity, title, artworkUrl)
    }

    fun setPlaybackHostVisible(visible: Boolean) {
        backgroundPlayback.setHostVisible(visible)
    }

    /**
     * Starts or switches to an online video session with bandwidth-aware quality selection and
     * dynamic [BufferPlan] window sizing. Never mutates the user's saved preferred quality.
     */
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
    ): VideoStream {
        require(streams.isNotEmpty()) { "没有可播放的视频流" }
        loadGeneration += 1L
        val chosen = StreamSelector.pick(streams, preferredQuality, bandwidthKbps)
        val isNewMedia = _state.value.siteId != siteId || _state.value.mediaId != mediaId
        if (isNewMedia) {
            backgroundPlayback.stop()
            stallTracker.reset()
            resetVideoPresentationForNewMedia()
        }
        attemptedFallbackUrls.add(chosen.url)

        activeStreamCacheEnabled = streamCacheEnabled
        activeSeekCacheEnabled = seekCacheEnabled
        activeLocalFilePath = null
        activeSourceRoot = ""
        activeTitle = title
        activeArtworkUrl = artworkUrl
        activeCacheKey = cacheKey(siteId, mediaId, chosen.quality.ifBlank { chosen.label })

        val plan = BufferPlanner.planFor(chosen, bandwidthKbps)
        val speed = _state.value.playbackSpeed
        val exo = ensurePlayer(speed)
        val mediaSource = sources.online(
            siteId = siteId,
            mediaId = mediaId,
            stream = chosen,
            cacheKey = activeCacheKey.orEmpty(),
            streamCacheEnabled = streamCacheEnabled,
            seekCacheEnabled = seekCacheEnabled,
            title = title,
            artworkUrl = artworkUrl,
        )

        exo.setMediaSource(mediaSource, startPositionMs.coerceAtLeast(0L))
        exo.playWhenReady = autoPlay && backgroundPlayback.hostVisible
        exo.prepare()

        _state.update {
            it.copy(
                isInitialized = true,
                siteId = siteId,
                mediaId = mediaId,
                title = title.ifBlank { if (isNewMedia) "" else it.title },
                sourceUrl = sourceUrl,
                currentStream = chosen,
                availableStreams = streams,
                videoWidth = if (isNewMedia) 0 else it.videoWidth,
                videoHeight = if (isNewMedia) 0 else it.videoHeight,
                audioTracks = if (isNewMedia) emptyList() else it.audioTracks,
                subtitleTracks = if (isNewMedia) emptyList() else it.subtitleTracks,
                subtitlesEnabled = if (isNewMedia) false else it.subtitlesEnabled,
                activeBufferPlan = plan,
                isOffline = false,
                isLocal = false,
                loopRange = if (isNewMedia) VideoLoopRange.NONE else it.loopRange,
                hasRefreshedExpiredStream = if (isNewMedia) false else it.hasRefreshedExpiredStream,
                autoDowngradeCount = if (isNewMedia) 0 else it.autoDowngradeCount,
                errorMessage = null,
                errorCode = null,
                lastNotice = null,
            )
        }
        syncSnapshot()
        return chosen
    }

    /**
     * Pre-warms offline cache metadata on IO before binding ExoPlayer on the main thread.
     */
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
            loadOfflineInternal(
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
                preResolvedHlsUri = hlsUri,
            )
        }
    }

    /**
     * Plays a downloaded video strictly from the permanent offline [DownloadCaches] (`upstream = null`).
     */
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
    ) {
        loadOfflineInternal(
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
            preResolvedHlsUri = downloadCaches.hlsUri(cacheKey, sourceRoot),
        )
    }

    private fun loadOfflineInternal(
        siteId: SiteId,
        mediaId: String,
        sourceUrl: String,
        cacheKey: String,
        sourceRoot: String,
        qualityLabel: String,
        startPositionMs: Long,
        autoPlay: Boolean,
        title: String,
        artworkUrl: String,
        preResolvedHlsUri: String?,
    ) {
        loadGeneration += 1L
        backgroundPlayback.stop()
        stallTracker.reset()
        resetVideoPresentationForNewMedia()
        activeLocalFilePath = null
        activeCacheKey = cacheKey
        activeSourceRoot = sourceRoot
        activeTitle = title
        activeArtworkUrl = artworkUrl

        val isHls = preResolvedHlsUri != null
        val effectiveUri = preResolvedHlsUri ?: sourceUrl.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: "https://raven.local/offline"
        val stream = VideoStream(
            quality = qualityLabel.ifBlank { cacheKey.substringAfterLast(':') },
            label = qualityLabel.ifBlank { cacheKey.substringAfterLast(':') },
            url = effectiveUri,
            isHls = isHls,
        )
        val exo = ensurePlayer(_state.value.playbackSpeed)
        val mediaSource = sources.offline(siteId, mediaId, stream, cacheKey, sourceRoot, title, artworkUrl)

        exo.setMediaSource(mediaSource, startPositionMs.coerceAtLeast(0L))
        exo.playWhenReady = autoPlay && backgroundPlayback.hostVisible
        exo.prepare()

        publishOfflineMedia(siteId, mediaId, title, sourceUrl, stream, isLocal = false)
    }

    /**
     * Plays a locally imported video file directly from disk with zero network access.
     */
    fun loadLocalFile(
        siteId: SiteId,
        mediaId: String,
        filePath: String,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
        title: String = "",
        artworkUrl: String = "",
    ) {
        val file = File(filePath)
        require(file.isFile && file.canRead()) { "本地视频文件不可用：$filePath" }
        loadGeneration += 1L
        backgroundPlayback.stop()
        stallTracker.reset()
        resetVideoPresentationForNewMedia()
        activeLocalFilePath = file.absolutePath
        activeCacheKey = null
        activeSourceRoot = ""
        activeTitle = title
        activeArtworkUrl = artworkUrl

        val exo = ensurePlayer(_state.value.playbackSpeed)
        val uri = Uri.fromFile(file)
        val mediaSource = sources.local(siteId, mediaId, file, title, artworkUrl)

        exo.setMediaSource(mediaSource, startPositionMs.coerceAtLeast(0L))
        exo.playWhenReady = autoPlay && backgroundPlayback.hostVisible
        exo.prepare()

        val localStream = VideoStream(quality = "local", label = "本地视频", url = uri.toString())
        publishOfflineMedia(siteId, mediaId, title, localStream.url, localStream, isLocal = true)
    }

    private fun publishOfflineMedia(
        siteId: SiteId,
        mediaId: String,
        title: String,
        sourceUrl: String,
        stream: VideoStream,
        isLocal: Boolean,
    ) {
        _state.update {
            it.copy(
                isInitialized = true,
                siteId = siteId,
                mediaId = mediaId,
                title = title,
                sourceUrl = sourceUrl,
                currentStream = stream,
                availableStreams = listOf(stream),
                videoWidth = 0,
                videoHeight = 0,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                subtitlesEnabled = false,
                activeBufferPlan = BufferPlanner.STANDARD_720P_PLAN,
                loopRange = VideoLoopRange.NONE,
                isOffline = true,
                isLocal = isLocal,
                hasRefreshedExpiredStream = false,
                autoDowngradeCount = 0,
                errorMessage = null,
                errorCode = null,
                lastNotice = null,
            )
        }
        syncSnapshot()
    }

    /**
     * Switches to another [VideoStream] for the current video using the attached ExoPlayer.
     */
    fun switchStream(
        stream: VideoStream,
        preservePosition: Boolean = true,
        notice: String? = null,
    ) {
        val snapshot = _state.value
        val siteId = snapshot.siteId ?: return
        val mediaId = snapshot.mediaId ?: return
        if (snapshot.isOffline || snapshot.isLocal) return

        val resumePos = if (preservePosition) (player?.currentPosition ?: snapshot.positionMs).coerceAtLeast(0L) else 0L
        val wasPlaying = player?.playWhenReady ?: snapshot.isPlaying
        val speed = player?.playbackParameters?.speed ?: snapshot.playbackSpeed
        val key = cacheKey(siteId, mediaId, stream.quality.ifBlank { stream.label })
        attemptedFallbackUrls.add(stream.url)
        presentation.resetWatchdog()
        activeCacheKey = key

        val plan = BufferPlanner.planFor(stream, linkSpeedEstimator.estimateKbps())
        val exo = ensurePlayer(speed)
        val mediaSource = sources.online(
            siteId = siteId,
            mediaId = mediaId,
            stream = stream,
            cacheKey = key,
            streamCacheEnabled = activeStreamCacheEnabled,
            seekCacheEnabled = activeSeekCacheEnabled,
            title = activeTitle,
            artworkUrl = activeArtworkUrl,
        )

        exo.setMediaSource(mediaSource, resumePos)
        exo.playWhenReady = wasPlaying
        exo.prepare()

        _state.update {
            it.copy(
                currentStream = stream,
                activeBufferPlan = plan,
                errorMessage = null,
                errorCode = null,
                lastNotice = notice,
            )
        }
        syncSnapshot()
    }

    /**
     * Performs a 1-time expired stream URL refresh, preserving playback position and quality tier.
     * Returns `true` if a fresh stream was loaded.
     */
    suspend fun refreshExpiredStream(
        refresher: suspend () -> List<VideoStream>,
    ): Boolean {
        val snapshot = _state.value
        val startGeneration = loadGeneration
        if (snapshot.isOffline || snapshot.isLocal || snapshot.hasRefreshedExpiredStream) return false
        val previous = snapshot.currentStream ?: return false
        _state.update { it.copy(hasRefreshedExpiredStream = true) }

        val freshStreams = try {
            refresher()
        } catch (ce: CancellationException) {
            _state.update { it.copy(hasRefreshedExpiredStream = false) }
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
        if (freshStreams.isEmpty()) return false
        val selected = StreamSelector.afterRefresh(freshStreams, previous, linkSpeedEstimator.estimateKbps())
        return withContext(dispatchers.main) {
            val current = _state.value
            if (loadGeneration != startGeneration ||
                current.siteId != snapshot.siteId ||
                current.mediaId != snapshot.mediaId
            ) {
                return@withContext false
            }
            _state.update { it.copy(availableStreams = freshStreams) }
            switchStream(selected, preservePosition = true, notice = "播放地址已自动刷新")
            true
        }
    }

    fun play() {
        player?.playWhenReady = true
        player?.play()
        syncSnapshot()
    }

    fun pause() {
        player?.pause()
        syncSnapshot()
    }

    fun togglePlayPause() {
        val exo = player ?: return
        if (exo.isPlaying) exo.pause() else exo.play()
        syncSnapshot()
    }

    fun seekTo(positionMs: Long) {
        val exo = player ?: return
        val duration = exo.duration.takeIf { it > 0L }
        val clamped = if (duration != null) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        exo.seekTo(clamped)
        // Manual seek outside an active A-B loop clears the loop range.
        val loop = _state.value.loopRange
        if (loop.isActive && !loop.contains(clamped)) {
            _state.update { it.copy(loopRange = VideoLoopRange.NONE) }
        }
        syncSnapshot()
    }

    fun seekBy(deltaMs: Long) {
        val current = player?.currentPosition ?: _state.value.positionMs
        seekTo(current + deltaMs)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        player?.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    // ---- A-B Loop Range ----

    fun setLoopStart(positionMs: Long = currentPositionMs()): VideoLoopRange {
        val updated = _state.value.loopRange.withStart(positionMs)
        _state.update { it.copy(loopRange = updated) }
        return updated
    }

    fun setLoopEnd(positionMs: Long = currentPositionMs()): VideoLoopRange {
        val updated = _state.value.loopRange.withEnd(positionMs)
        _state.update { it.copy(loopRange = updated) }
        return updated
    }

    fun clearLoop() {
        _state.update { it.copy(loopRange = VideoLoopRange.NONE) }
    }

    /**
     * Periodic tick (recommended ~100ms while playing in foreground) checking A-B loop repeat
     * and duration validity. Returns `true` when it jumped back to point A.
     */
    fun evaluateLoopTick(): Boolean {
        val exo = player ?: return false
        syncSnapshot()
        val duration = exo.duration.takeIf { it > 0L } ?: 0L
        val pos = exo.currentPosition.coerceAtLeast(0L)
        val loop = _state.value.loopRange
        if (duration > 0L && !loop.isValidFor(duration)) {
            _state.update { it.copy(loopRange = VideoLoopRange.NONE) }
            return false
        }
        if (loop.shouldRepeat(pos, exo.isPlaying)) {
            exo.seekTo(loop.startMs)
            syncSnapshot()
            return true
        }
        return false
    }

    /**
     * Stall observation is retained for diagnostics, but never changes the selected stream.
     * Recovery stays on the same quality and lets ExoPlayer buffer or report the actual error.
     */
    fun evaluateStallTick(): VideoStream? {
        val snapshot = _state.value
        if (snapshot.isOffline || snapshot.isLocal) return null
        val exo = player ?: return null
        stallTracker.evaluate(
            positionMs = exo.currentPosition.coerceAtLeast(0L),
            isBuffering = exo.playbackState == Player.STATE_BUFFERING && exo.playWhenReady,
            nowMs = clockMs(),
        )
        return null
    }

    private fun resetVideoPresentationForNewMedia() {
        attemptedFallbackUrls.clear()
        presentation.reset()
    }

    private fun tryFallbackToCompatibleStream(reasonPrefix: String): Boolean {
        val snapshot = _state.value
        if (snapshot.isOffline || snapshot.isLocal) return false
        val current = snapshot.currentStream ?: return false
        attemptedFallbackUrls.add(current.url)
        val fallback = pickCompatibleFallbackStream(
            available = snapshot.availableStreams,
            current = current,
            attemptedUrls = attemptedFallbackUrls,
        ) ?: return false
        attemptedFallbackUrls.add(fallback.url)
        val label = fallback.label.ifBlank { fallback.quality }
        RavenLog.w(
            "Player",
            "auto-fallback ${snapshot.siteId?.value}/${snapshot.mediaId}: " +
                "${current.label} -> $label ($reasonPrefix)",
        )
        switchStream(
            stream = fallback,
            preservePosition = true,
            notice = "$reasonPrefix，已自动切换至 $label",
        )
        return true
    }

    fun openSeekPreview(siteId: SiteId): SeekPreviewController = SeekPreviewController(
        context = appContext,
        http = seekPreviewHttp,
        siteId = siteId,
        localDecoder = runCatching { openLocalSeekPreview() }.getOrNull(),
        dispatchers = dispatchers,
    )

    /**
     * Opens a [LocalSeekPreviewDecoder] for either the active local video file OR a complete
     * offline downloaded MP4 in [DownloadCaches]. Returns `null` for online or HLS streams.
     */
    private fun openLocalSeekPreview(): LocalSeekPreviewDecoder? {
        activeLocalFilePath?.let { path ->
            val file = File(path)
            if (file.isFile && file.canRead()) {
                return LocalSeekPreviewDecoder.forLocalFile(file, dispatchers)
            }
        }
        val key = activeCacheKey
        if (_state.value.isOffline && !key.isNullOrBlank()) {
            return LocalSeekPreviewDecoder.forOfflineMp4(downloadCaches, key, activeSourceRoot, dispatchers)
        }
        return null
    }

    fun clearNotice() {
        _state.update { it.copy(lastNotice = null) }
    }

    /**
     * Drops a stale playback error before a retry so the overlay can show its own loading state
     * instead of leaving the old error card on screen.
     */
    fun clearPlaybackError() {
        _state.update { it.copy(errorMessage = null, errorCode = null) }
    }

    fun currentPositionMs(): Long = player?.currentPosition?.coerceAtLeast(0L) ?: _state.value.positionMs

    fun syncSnapshot(clearError: Boolean = false) {
        val exo = player ?: return
        presentation.snapshot(exo, clearError, displayingVideo = backgroundPlayback.request == null)
    }

    fun release() {
        loadGeneration += 1L
        backgroundPlayback.release()
        sources.close()
        player?.removeListener(playerListener)
        player?.release()
        player = null
        activeCacheKey = null
        activeSourceRoot = ""
        activeLocalFilePath = null
        activeTitle = ""
        activeArtworkUrl = ""
        stallTracker.reset()
        _state.value = PlayerEngineState()
    }

    fun selectAudioTrack(groupIndex: Int, trackIndex: Int) {
        player?.let { PlayerTrackSelectorBridge.select(it, C.TRACK_TYPE_AUDIO, groupIndex, trackIndex) }
    }

    fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int) {
        player?.let { PlayerTrackSelectorBridge.select(it, C.TRACK_TYPE_TEXT, groupIndex, trackIndex) }
    }

    fun disableSubtitles() {
        player?.let(PlayerTrackSelectorBridge::disableSubtitles)
    }

    private fun ensurePlayer(speed: Float): ExoPlayer {
        val existing = player
        if (existing != null) {
            // Reuse the attached video surface across quality switches.
            existing.setPlaybackSpeed(speed.coerceIn(MIN_SPEED, MAX_SPEED))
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
                setPlaybackSpeed(speed.coerceIn(MIN_SPEED, MAX_SPEED))
                addListener(playerListener)
            }
        player = created
        backgroundPlayback.attachPlayer(created)
        return created
    }

    companion object {
        const val MIN_SPEED: Float = 0.25f
        const val MAX_SPEED: Float = 4.0f
        const val MIN_PIP_RATIO: Float = 1f / 2.39f
        const val MAX_PIP_RATIO: Float = 2.39f
        const val NO_VIDEO_FRAME_WATCHDOG_MS: Long = 3_500L

        fun cacheKey(siteId: SiteId, mediaId: String, quality: String): String =
            "${siteId.value}:$mediaId:$quality"

        fun isDecoderErrorCode(errorCode: Int): Boolean =
            errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED

        /**
         * Selects the best alternative [VideoStream] when the current stream fails to decode or
         * renders audio-only: prefers same-tier alternate packaging (`HLS <-> MP4`) first, then the
         * highest lower-resolution tier, and finally any untried candidate.
         */
        fun pickCompatibleFallbackStream(
            available: List<VideoStream>,
            current: VideoStream,
            attemptedUrls: Set<String> = emptySet(),
        ): VideoStream? {
            val candidates = available.filter { it.url != current.url && it.url !in attemptedUrls }
            if (candidates.isEmpty()) return null
            val currentHeight = StreamSelector.extractHeight(current)
            if (currentHeight > 0) {
                val sameTier = candidates.firstOrNull { StreamSelector.extractHeight(it) == currentHeight }
                if (sameTier != null) return sameTier
                val lowerTier = candidates
                    .filter { StreamSelector.extractHeight(it) in 1 until currentHeight }
                    .maxByOrNull { StreamSelector.extractHeight(it) }
                if (lowerTier != null) return lowerTier
            }
            return candidates
                .filter { StreamSelector.extractHeight(it) in 1..1080 }
                .maxByOrNull { StreamSelector.extractHeight(it) }
                ?: candidates.firstOrNull()
        }

        /**
         * Pure-Kotlin PiP aspect ratio numerator/denominator pair clamped to Android's strict
         * `[1/2.39, 2.39]` PiP bounds so `PictureInPictureParams.Builder.setAspectRatio` never throws.
         */
        fun computePipAspectRatio(width: Int, height: Int): Pair<Int, Int>? {
            if (width <= 0 || height <= 0) return null
            val raw = width.toFloat() / height.toFloat()
            val clamped = raw.coerceIn(MIN_PIP_RATIO, MAX_PIP_RATIO)
            val numerator = (clamped * 1_000f).roundToInt().coerceIn(419, 2_390)
            return numerator to 1_000
        }
    }
}
