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
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.MediaSource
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
    private val isIncognito: (SiteId?) -> Boolean = { false },
) {
    private val appContext = context.applicationContext
    private val sources = PlayerMediaSourceAssembler(appContext, downloadCaches, transportFactory)
    private val subtitleDocuments = PlayerSubtitleDocuments(appContext)
    private var activeSubtitle: PlayerSubtitleDocument? = null
    private var subtitleMergeAllowed = true
    private val _externalSubtitle = MutableStateFlow<PlayerExternalSubtitle?>(null)
    val externalSubtitle: StateFlow<PlayerExternalSubtitle?> = _externalSubtitle.asStateFlow()
    private val stallTracker = StallTracker(clockMs)
    private val volumeBoost = PlayerVolumeBoost()

    private var player: ExoPlayer? = null
    private var loopBoundaryMessage: PlayerMessage? = null
    private var loopBoundaryGeneration = 0L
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
    internal val backgroundPlayback = PlayerBackgroundPlayback(
        context = appContext,
        onVideoTrackRestored = presentation::onVideoTrackRestored,
        onStartFailed = { notice -> _state.update { it.copy(lastNotice = notice) } },
    )
    private val playerListener = PlayerEngineListener(
        state = _state,
        player = { player },
        presentation = presentation,
        stallTracker = stallTracker,
        clockMs = clockMs,
        syncSnapshot = ::syncSnapshot,
        fallback = ::tryFallbackToCompatibleStream,
        repeatLoopAtEnd = ::evaluateLoopTick,
        fallbackFromSubtitleMerge = ::fallbackFromSubtitleMerge,
        onAudioSessionChanged = volumeBoost::onAudioSessionIdChanged,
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
        checkpointProgress: (force: Boolean) -> Unit = {},
    ): Boolean {
        val exo = player ?: return false
        val playback = _state.value
        return backgroundPlayback.start(
            exo, playback.siteId, playback.isOffline, sessionActivity, title, artworkUrl, checkpointProgress,
        )
    }

    fun setPlaybackHostVisible(visible: Boolean) {
        backgroundPlayback.setHostVisible(visible)
    }

    /** Stops background video playback so audio playback never overlaps or shows dual media notifications. */
    fun stopForAudio() {
        player?.pause()
        backgroundPlayback.stop()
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
        subtitleMergeAllowed = true
        attemptedFallbackUrls.add(chosen.url)

        val incognito = isIncognito(siteId)
        activeStreamCacheEnabled = streamCacheEnabled && !incognito
        activeSeekCacheEnabled = seekCacheEnabled && !incognito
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
            streamCacheEnabled = activeStreamCacheEnabled,
            seekCacheEnabled = activeSeekCacheEnabled,
            title = title,
            artworkUrl = artworkUrl,
            incognito = incognito,
        )

        replaceMediaSource(exo, mediaSource, startPositionMs, autoPlay && backgroundPlayback.hostVisible)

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

        replaceMediaSource(exo, mediaSource, startPositionMs, autoPlay && backgroundPlayback.hostVisible)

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

        replaceMediaSource(exo, mediaSource, startPositionMs, autoPlay && backgroundPlayback.hostVisible)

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
        subtitleMergeAllowed = true
        activeCacheKey = key

        val incognito = isIncognito(siteId)
        val plan = BufferPlanner.planFor(stream, linkSpeedEstimator.estimateKbps())
        val exo = ensurePlayer(speed)
        val mediaSource = sources.online(
            siteId = siteId,
            mediaId = mediaId,
            stream = stream,
            cacheKey = key,
            streamCacheEnabled = activeStreamCacheEnabled && !incognito,
            seekCacheEnabled = activeSeekCacheEnabled && !incognito,
            title = activeTitle,
            artworkUrl = activeArtworkUrl,
            incognito = incognito,
        )

        replaceMediaSource(exo, mediaSource, resumePos, wasPlaying)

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
        val exo = player ?: return
        prepareForPlay(exo, restartAtFirstTrack = false)
        exo.playWhenReady = true
        exo.play()
        syncSnapshot()
    }

    fun pause() {
        player?.pause()
        syncSnapshot()
    }

    fun togglePlayPause() {
        val exo = player ?: return
        if (shouldPauseOnToggle(exo)) {
            exo.pause()
            syncSnapshot()
        } else {
            play()
        }
    }

    fun seekTo(positionMs: Long) {
        val exo = player ?: return
        val duration = exo.duration.takeIf { it > 0L }
        val clamped = if (duration != null) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        // Cancel the loop before seeking outside it so B cannot fire during the seek.
        if (!_state.value.loopRange.contains(clamped)) clearLoop()
        exo.seekTo(clamped)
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

    /** Configures Android native `LoudnessEnhancer` volume boost (`100..200`, `100` releases). */
    fun setVolumeBoostPercent(percent: Int) {
        val sessionId = player?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
        val clamped = volumeBoost.setBoostPercent(percent, sessionId)
        _state.update { it.copy(volumeBoostPercent = clamped) }
    }

    // ---- A-B Loop Range ----

    fun setLoopStart(positionMs: Long = currentPositionMs()): VideoLoopRange {
        val updated = _state.value.loopRange.withStart(positionMs)
        updateLoop(updated)
        return updated
    }

    fun setLoopEnd(positionMs: Long = currentPositionMs()): VideoLoopRange {
        val updated = _state.value.loopRange.withEnd(positionMs)
        require(player?.duration?.let { it <= 0L || updated.isValidFor(it) } != false) {
            "B 点超出视频时长"
        }
        updateLoop(updated)
        evaluateLoopTick()
        return updated
    }

    fun clearLoop() = updateLoop(VideoLoopRange.NONE)

    fun playLoop(range: VideoLoopRange): Boolean {
        val exo = player ?: return false
        if (!exo.isCurrentMediaItemSeekable || !range.isActive || !isLoopValid(exo, range)) return false
        updateLoop(range)
        seekToLoopStart(exo, range)
        exo.play()
        syncSnapshot()
        return true
    }

    /** Refreshes progress and also handles B at the exact end of the media window. */
    fun evaluateLoopTick(): Boolean {
        val exo = player ?: return false
        val repeated = repeatLoopIfDue(exo)
        syncSnapshot()
        return repeated
    }

    private fun updateLoop(range: VideoLoopRange) {
        _state.update { it.copy(loopRange = range) }
        scheduleLoopBoundary()
    }

    private fun scheduleLoopBoundary() {
        cancelLoopBoundary()
        val exo = player ?: return
        val loop = _state.value.loopRange
        if (!loop.isActive || exo.mediaItemCount == 0) return
        val generation = loopBoundaryGeneration
        loopBoundaryMessage = exo.createMessage { _, _ ->
            if (generation == loopBoundaryGeneration && repeatLoopIfDue(exo, atBoundary = true)) {
                syncSnapshot()
            }
        }.setLooper(exo.applicationLooper)
            .setPosition(loop.endMs)
            .send()
    }

    private fun repeatLoopIfDue(exo: ExoPlayer, atBoundary: Boolean = false): Boolean {
        val loop = _state.value.loopRange
        if (!isLoopValid(exo, loop)) {
            clearLoop()
            return false
        }
        val ended = exo.playbackState == Player.STATE_ENDED && exo.playWhenReady
        val boundaryWhileBuffering = atBoundary && exo.playbackState == Player.STATE_BUFFERING &&
            exo.playWhenReady && exo.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
        if (!loop.isActive || !exo.isCurrentMediaItemSeekable || !(exo.isPlaying || ended || boundaryWhileBuffering)) return false
        if (!atBoundary && exo.currentPosition < loop.endMs && !ended) return false
        seekToLoopStart(exo, loop)
        return true
    }

    private fun isLoopValid(exo: ExoPlayer, loop: VideoLoopRange): Boolean =
        exo.duration <= 0L || loop.isValidFor(exo.duration)

    private fun cancelLoopBoundary() {
        loopBoundaryGeneration++
        loopBoundaryMessage?.cancel()
        loopBoundaryMessage = null
    }

    private fun seekToLoopStart(exo: ExoPlayer, loop: VideoLoopRange) {
        // Invalidate any scheduled B callback before seeking (the foreground tick can win the race).
        cancelLoopBoundary()
        // Keep regular scrubbing fast while resolving B → A to the saved timestamp.
        val previous = exo.seekParameters
        exo.setSeekParameters(SeekParameters.EXACT)
        try {
            exo.seekTo(loop.startMs)
        } finally {
            exo.setSeekParameters(previous)
        }
        scheduleLoopBoundary()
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
        clearLoop()
        if (_state.value.externalSubtitleSelected) player?.let(PlayerTrackSelectorBridge::clearSubtitleSelection)
        activeSubtitle = null
        subtitleMergeAllowed = true
        updateExternalSubtitleSelection(false)
        _state.update { it.copy(durationMs = 0L) }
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
        clearLoop()
        volumeBoost.release()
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
        activeSubtitle = null
        _externalSubtitle.value = null
        stallTracker.reset()
        _state.value = PlayerEngineState()
    }

    fun selectAudioTrack(groupIndex: Int, trackIndex: Int) {
        player?.let { PlayerTrackSelectorBridge.select(it, C.TRACK_TYPE_AUDIO, groupIndex, trackIndex) }
    }

    fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int) {
        val exo = player ?: return
        updateExternalSubtitleSelection(false)
        PlayerTrackSelectorBridge.select(exo, C.TRACK_TYPE_TEXT, groupIndex, trackIndex)
    }

    fun disableSubtitles() {
        updateExternalSubtitleSelection(false)
        player?.let(PlayerTrackSelectorBridge::disableSubtitles)
    }

    fun selectExternalSubtitle() {
        val exo = player ?: return
        if (activeSubtitle == null) return
        updateExternalSubtitleSelection(true)
        PlayerTrackSelectorBridge.clearSubtitleSelection(exo)
        PlayerTrackSelectorBridge.selectExternalSubtitle(exo, exo.currentTracks)
    }

    suspend fun loadExternalSubtitle(
        siteId: SiteId,
        mediaId: String,
        uri: Uri? = null,
        remember: Boolean = true,
    ): ExternalSubtitleLoadResult {
        if (!hasCurrentMedia(siteId, mediaId) || (uri == null && activeSubtitle != null)) {
            return ExternalSubtitleLoadResult.IGNORE
        }
        val generation = loadGeneration
        val key = "${siteId.value}:$mediaId"
        val document = withContext<Result<PlayerSubtitleDocument>?>(dispatchers.io) {
            val selectedUri = uri ?: subtitleDocuments.rememberedUri(key) ?: return@withContext null
            try {
                if (uri == null && !subtitleDocuments.hasReadGrant(selectedUri)) {
                    throw SecurityException("Subtitle document grant has expired")
                }
                Result.success(subtitleDocuments.read(selectedUri))
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                if (uri == null && (error is SecurityException || error is UnsupportedSubtitleException)) {
                    subtitleDocuments.forget(key, selectedUri)
                }
                Result.failure(error)
            }
        } ?: return ExternalSubtitleLoadResult.IGNORE
        if (loadGeneration != generation || !hasCurrentMedia(siteId, mediaId)) return ExternalSubtitleLoadResult.IGNORE
        val loaded = document.getOrElse { error ->
            return if (error is UnsupportedSubtitleException && uri != null) {
                ExternalSubtitleLoadResult.UNSUPPORTED
            } else {
                ExternalSubtitleLoadResult.UNAVAILABLE
            }
        }
        activeSubtitle = loaded
        selectExternalSubtitle()
        if (uri == null || !remember) return ExternalSubtitleLoadResult.LOADED
        val saved = withContext(dispatchers.io) {
            runCatching { subtitleDocuments.remember(key, uri) }.getOrDefault(false)
        }
        return if (saved) ExternalSubtitleLoadResult.LOADED else ExternalSubtitleLoadResult.SESSION_ONLY
    }

    suspend fun removeExternalSubtitle(siteId: SiteId, mediaId: String, forget: Boolean) {
        if (!hasCurrentMedia(siteId, mediaId) || activeSubtitle == null) return
        activeSubtitle = null
        if (_state.value.externalSubtitleSelected) player?.let(PlayerTrackSelectorBridge::clearSubtitleSelection)
        updateExternalSubtitleSelection(false)
        if (forget) withContext(dispatchers.io) { subtitleDocuments.forget("${siteId.value}:$mediaId") }
    }

    private fun hasCurrentMedia(siteId: SiteId, mediaId: String): Boolean {
        val snapshot = _state.value
        return player != null && snapshot.isInitialized && snapshot.siteId == siteId && snapshot.mediaId == mediaId
    }

    private fun updateExternalSubtitleSelection(selected: Boolean) {
        val exo = player
        val textDisabled = exo?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
        _state.update {
            val updated = it.copy(
                externalSubtitleLabel = activeSubtitle?.subtitle?.label,
                externalSubtitleSelected = selected,
            )
            if (exo == null) updated else PlayerTrackSelectorBridge.updateOptions(updated, exo.currentTracks, textDisabled)
        }
        _externalSubtitle.value = activeSubtitle?.subtitle?.takeIf { selected }
    }

    private fun fallbackFromSubtitleMerge(): Boolean {
        if (activeSubtitle == null || !subtitleMergeAllowed) return false
        subtitleMergeAllowed = false
        return reloadForSubtitle()
    }

    private fun reloadForSubtitle(): Boolean {
        val exo = player ?: return false
        val snapshot = _state.value
        val siteId = snapshot.siteId ?: return false
        val mediaId = snapshot.mediaId ?: return false
        val stream = snapshot.currentStream ?: return false
        val resumePosition = exo.currentPosition
        val shouldPlay = exo.playWhenReady && exo.playbackState != Player.STATE_ENDED
        val source = when {
            snapshot.isLocal -> {
                val path = activeLocalFilePath ?: return false
                sources.local(siteId, mediaId, File(path), activeTitle, activeArtworkUrl)
            }
            snapshot.isOffline -> sources.offline(
                siteId = siteId,
                mediaId = mediaId,
                stream = stream,
                cacheKey = activeCacheKey.orEmpty(),
                sourceRoot = activeSourceRoot,
                title = activeTitle,
                artworkUrl = activeArtworkUrl,
            )
            else -> {
                val incognito = isIncognito(siteId)
                sources.online(
                    siteId = siteId,
                    mediaId = mediaId,
                    stream = stream,
                    cacheKey = activeCacheKey.orEmpty(),
                    streamCacheEnabled = activeStreamCacheEnabled && !incognito,
                    seekCacheEnabled = activeSeekCacheEnabled && !incognito,
                    title = activeTitle,
                    artworkUrl = activeArtworkUrl,
                    incognito = incognito,
                )
            }
        }
        replaceMediaSource(exo, source, resumePosition, shouldPlay)
        syncSnapshot()
        return true
    }

    private fun replaceMediaSource(exo: ExoPlayer, source: MediaSource, positionMs: Long, playWhenReady: Boolean) {
        cancelLoopBoundary()
        val subtitle = activeSubtitle.takeIf { subtitleMergeAllowed }
        exo.setMediaSource(sources.withSubtitle(source, subtitle), positionMs.coerceAtLeast(0L))
        exo.playWhenReady = playWhenReady
        exo.prepare()
        scheduleLoopBoundary()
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
        if (volumeBoost.boostPercent > PlayerVolumeBoost.MIN_PERCENT) {
            volumeBoost.onAudioSessionIdChanged(created.audioSessionId)
        }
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
