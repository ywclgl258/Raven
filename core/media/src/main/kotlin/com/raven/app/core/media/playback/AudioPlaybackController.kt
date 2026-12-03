@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.download.DownloadNotifications
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** 一次音声播放请求：作品元信息 + 全部音轨（多文件作品按顺序连播）。 */
data class AudioWorkPlayback(
    val siteId: SiteId,
    val mediaId: String,
    val workUrl: String,
    val title: String,
    val coverUrl: String,
    val streams: List<VideoStream>,
    /** 音轨显示名（与 [streams] 一一对应；空串回退为「音轨 N」）。 */
    val trackLabels: List<String> = emptyList(),
    val startTrackIndex: Int = 0,
    val startPositionMs: Long = 0L,
    val queueToken: String? = null,
)

/** 音声播放循环模式：顺序播放 / 列表循环 / 单轨循环。 */
enum class AudioRepeatMode(val label: String) {
    SEQUENTIAL("顺序播放"),
    REPEAT_ALL("列表循环"),
    REPEAT_ONE("单轨循环");

    fun next(): AudioRepeatMode = when (this) {
        SEQUENTIAL -> REPEAT_ALL
        REPEAT_ALL -> REPEAT_ONE
        REPEAT_ONE -> SEQUENTIAL
    }

    fun toExoRepeatMode(): Int = when (this) {
        SEQUENTIAL -> Player.REPEAT_MODE_OFF
        REPEAT_ALL -> Player.REPEAT_MODE_ALL
        REPEAT_ONE -> Player.REPEAT_MODE_ONE
    }

    companion object {
        fun fromExoRepeatMode(mode: Int): AudioRepeatMode = when (mode) {
            Player.REPEAT_MODE_ONE -> REPEAT_ONE
            Player.REPEAT_MODE_ALL -> REPEAT_ALL
            else -> SEQUENTIAL
        }
    }
}

/** 音声后台睡眠定时状态快照（支持倒计时与“播完本轨暂停”）。 */
data class AudioSleepTimerState(
    val remainingMs: Long = 0L,
    val durationMinutes: Int? = null,
    val stopAfterCurrentTrack: Boolean = false,
) {
    val isActive: Boolean get() = stopAfterCurrentTrack || remainingMs > 0L

    val formattedRemaining: String
        get() {
            if (stopAfterCurrentTrack) return "本轨后停"
            if (remainingMs <= 0L) return ""
            val totalSeconds = ((remainingMs + 999L) / 1_000L).coerceAtLeast(0L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                "%d:%02d:%02d".format(hours, minutes, seconds)
            } else {
                "%02d:%02d".format(minutes, seconds)
            }
        }
}

/** 音声播放状态快照，驱动详情页与底部迷你控制栏。`null` 表示当前没有会话。 */
data class AudioPlaybackState(
    val siteId: SiteId,
    val mediaId: String,
    val workUrl: String,
    val title: String,
    val coverUrl: String,
    val trackLabels: List<String>,
    val currentTrackIndex: Int,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val speed: Float,
    val errorMessage: String? = null,
    val repeatMode: AudioRepeatMode = AudioRepeatMode.SEQUENTIAL,
    val isEnded: Boolean = false,
    val queueToken: String? = null,
) {
    val compositeKey: String get() = "${siteId.value}:$mediaId"
    val currentTrackLabel: String
        get() = trackLabels.getOrNull(currentTrackIndex)?.takeIf { it.isNotBlank() }
            ?: if (trackLabels.size > 1) "音轨 ${currentTrackIndex + 1}" else title
}

/**
 * 独立于视频主控（[PlayerSessionController]）的音声播放内核：
 * 持有自己的 ExoPlayer（纯音频）+ MediaSession，交给 [AudioPlaybackService] 提供系统通知与
 * 锁屏/蓝牙控制。用户离开音声页浏览漫画/写真时继续播放；开视频时由宿主调用 [stopForVideo] 打断。
 */
class AudioPlaybackController(
    context: Context,
    private val transportFactory: MediaTransportDataSourceFactory,
    private val settingsDataStore: SettingsDataStore,
    history: HistoryRepository,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val onStartingPlayback: () -> Unit = {},
    private val artworkBitmapLoader: BitmapLoader? = null,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val progressRecorder = AudioProgressRecorder(scope, dispatchers.io) { progress ->
        if (!settingsDataStore.readPersistedSettings().isIncognitoForSite(progress.siteId) &&
            privateLibrary?.current()?.allowsMedia(progress.siteId, progress.mediaId) != false
        ) {
            history.saveWatchProgress(progress)
        }
    }
    private var player: ExoPlayer? = null
    private var sessionPlayer: BackgroundSessionPlayer? = null
    private var mediaSession: MediaSession? = null
    private var tickerJob: Job? = null
    private var settingsJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var sleepTimerDeadlineElapsedMs: Long? = null
    private var currentWork: AudioWorkPlayback? = null
    private var serviceStartPending: Boolean = false
    private var safeCoverMode: Boolean = false
    private var presentationSettings: AppSettings? = null
    private var lastErrorMessage: String? = null
    private var preferredSpeed: Float = 1.0f

    private val _state = MutableStateFlow<AudioPlaybackState?>(null)
    val state: StateFlow<AudioPlaybackState?> = _state.asStateFlow()

    private val _repeatMode = MutableStateFlow(AudioRepeatMode.SEQUENTIAL)
    val repeatMode: StateFlow<AudioRepeatMode> = _repeatMode.asStateFlow()

    private val _sleepTimer = MutableStateFlow(AudioSleepTimerState())
    val sleepTimer: StateFlow<AudioSleepTimerState> = _sleepTimer.asStateFlow()

    /** Syncs Boss Key / decoy-session safe cover mode so audio notifications redact title & artwork. */
    fun setSafeCoverMode(enabled: Boolean) {
        if (safeCoverMode == enabled) return
        safeCoverMode = enabled
        if (enabled) (artworkBitmapLoader as? RavenMediaBitmapLoader)?.clearCache()
        updateSessionPresentation()
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                lastErrorMessage = null
                player?.setWakeMode(C.WAKE_MODE_NETWORK)
            } else {
                player?.setWakeMode(C.WAKE_MODE_NONE)
            }
            syncFromPlayer()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) lastErrorMessage = null
            if (shouldClearStopAfterTrackOnPlaybackState(playbackState, _sleepTimer.value.stopAfterCurrentTrack)) {
                _sleepTimer.value = AudioSleepTimerState()
            }
            syncFromPlayer()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = syncFromPlayer()

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) {
                player?.pause()
            }
            syncFromPlayer()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (shouldPauseOnAudioTrackTransition(reason, _sleepTimer.value.stopAfterCurrentTrack)) {
                _sleepTimer.value = AudioSleepTimerState()
                player?.pause()
                player?.setWakeMode(C.WAKE_MODE_NONE)
            }
            updateSessionPresentation()
            syncFromPlayer()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _repeatMode.value = AudioRepeatMode.fromExoRepeatMode(repeatMode)
            syncFromPlayer()
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = syncFromPlayer()

        override fun onPlayerError(error: PlaybackException) {
            RavenLog.w("AudioPlayback", "playback error ${error.errorCodeName}", error)
            lastErrorMessage = "播放失败（${error.errorCodeName}），请换轨或重试"
            _state.update { it?.copy(errorMessage = lastErrorMessage) }
        }
    }

    /** 供 [AudioPlaybackService] 认领的会话；无会话时返回 `null`。 */
    fun currentSession(): MediaSession? = mediaSession

    /** 当前是否已有音声会话（含暂停态）。 */
    fun hasSession(): Boolean = _state.value != null

    /**
     * 开始/切换播放。多轨作品一次性装入播放列表，播完自动接下一轨。
     * 必须在主线程调用。
     */
    fun play(request: AudioWorkPlayback) {
        if (request.streams.isEmpty() || !allowsPlayback(request)) return
        onStartingPlayback()
        val exo = ensurePlayer()
        if (currentWork != null) syncFromPlayer(forceSave = true)
        currentWork = request
        lastErrorMessage = null
        _state.update { previous ->
            if (previous?.compositeKey == "${request.siteId.value}:${request.mediaId}") {
                previous.copy(errorMessage = null)
            } else {
                null
            }
        }

        val mediaSources = request.streams.mapIndexed { index, stream ->
            buildAudioMediaSource(transportFactory, request, index, stream)
        }
        val startIndex = request.startTrackIndex.coerceIn(0, request.streams.lastIndex)
        exo.setMediaSources(mediaSources, startIndex, request.startPositionMs.coerceAtLeast(0L))
        exo.repeatMode = _repeatMode.value.toExoRepeatMode()
        exo.setPlaybackSpeed(preferredSpeed)
        exo.setWakeMode(C.WAKE_MODE_NETWORK)
        exo.playWhenReady = true
        exo.prepare()
        updateSessionPresentation(startIndex)
        syncFromPlayer()
        startAudioService()
    }

    fun resume() {
        val exo = player ?: return
        val work = currentWork ?: return
        if (!allowsPlayback(work)) return
        onStartingPlayback()
        lastErrorMessage = null
        if (prepareForPlay(exo, restartAtFirstTrack = true)) {
            updateSessionPresentation(0)
        }
        exo.setWakeMode(C.WAKE_MODE_NETWORK)
        exo.play()
        syncFromPlayer()
        startAudioService()
    }

    fun pause() {
        player?.pause()
        player?.setWakeMode(C.WAKE_MODE_NONE)
        syncFromPlayer()
    }

    fun togglePlayPause() {
        val exo = player ?: return
        if (shouldPauseOnToggle(exo)) {
            pause()
        } else {
            resume()
        }
    }

    fun seekTo(positionMs: Long) {
        val exo = player ?: return
        val duration = exo.duration.takeIf { it > 0L }
        exo.seekTo(clampSeekPositionMs(positionMs, duration))
        syncFromPlayer()
    }

    fun seekBy(deltaMs: Long) {
        val exo = player ?: return
        seekTo(exo.currentPosition + deltaMs)
    }

    fun seekToTrack(index: Int) {
        val exo = player ?: return
        if (exo.mediaItemCount <= 0) return
        val target = index.coerceIn(0, exo.mediaItemCount - 1)
        lastErrorMessage = null
        exo.seekTo(target, 0L)
        if (exo.playbackState == Player.STATE_IDLE) {
            exo.prepare()
        }
        if (exo.playWhenReady) {
            onStartingPlayback()
            exo.setWakeMode(C.WAKE_MODE_NETWORK)
            startAudioService()
        }
        updateSessionPresentation(target)
        syncFromPlayer()
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        preferredSpeed = clamped
        player?.setPlaybackSpeed(clamped)
        syncFromPlayer()
    }

    fun setRepeatMode(mode: AudioRepeatMode) {
        _repeatMode.value = mode
        player?.repeatMode = mode.toExoRepeatMode()
        syncFromPlayer()
    }

    fun cycleRepeatMode(): AudioRepeatMode {
        val next = _repeatMode.value.next()
        setRepeatMode(next)
        return next
    }

    /** 设置后台睡眠定时（1–180 分钟），离开音声详情页仍继续倒计时，到期自动暂停。 */
    fun setSleepTimerMinutes(minutes: Int): Boolean {
        val validMinutes = normalizeAudioSleepMinutes(minutes) ?: return false
        sleepTimerJob?.cancel()
        val durationMs = validMinutes * 60_000L
        val deadline = SystemClock.elapsedRealtime() + durationMs
        sleepTimerDeadlineElapsedMs = deadline
        _sleepTimer.value = AudioSleepTimerState(
            remainingMs = durationMs,
            durationMinutes = validMinutes,
            stopAfterCurrentTrack = false,
        )
        sleepTimerJob = scope.launch {
            while (isActive) {
                val targetDeadline = sleepTimerDeadlineElapsedMs ?: break
                val remaining = computeAudioSleepRemainingMs(targetDeadline, SystemClock.elapsedRealtime())
                if (remaining <= 0L) {
                    sleepTimerDeadlineElapsedMs = null
                    _sleepTimer.value = AudioSleepTimerState()
                    pause()
                    break
                }
                _sleepTimer.value = AudioSleepTimerState(
                    remainingMs = remaining,
                    durationMinutes = validMinutes,
                    stopAfterCurrentTrack = false,
                )
                delay(remaining.coerceAtMost(SLEEP_TIMER_POLL_MS))
            }
        }
        return true
    }

    /** 设置“播完当前音轨后暂停”，适合 ASMR 助眠避免句中截断。 */
    fun setSleepAfterCurrentTrack() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerDeadlineElapsedMs = null
        _sleepTimer.value = AudioSleepTimerState(
            remainingMs = 0L,
            durationMinutes = null,
            stopAfterCurrentTrack = true,
        )
    }

    /** 取消当前睡眠定时。 */
    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerDeadlineElapsedMs = null
        if (_sleepTimer.value.isActive) {
            _sleepTimer.value = AudioSleepTimerState()
        }
    }

    fun clearError() {
        lastErrorMessage = null
        _state.update { it?.copy(errorMessage = null) }
    }

    /**
     * 重试当前轨（例如 URL 过期后由上层重新解析出新的流再调用 [play]）。
     */
    fun retryWithStreams(streams: List<VideoStream>, trackLabels: List<String> = emptyList()) {
        val work = currentWork ?: return
        if (streams.isEmpty()) return
        val positionMs = player?.currentPosition ?: _state.value?.positionMs ?: 0L
        play(
            work.copy(
                streams = streams,
                trackLabels = trackLabels.ifEmpty { work.trackLabels },
                startTrackIndex = player?.currentMediaItemIndex ?: work.startTrackIndex,
                startPositionMs = positionMs,
            ),
        )
    }

    /** 完全停止并销毁会话（关闭迷你栏、停掉通知）。 */
    fun stop() {
        syncFromPlayer(forceSave = true)
        cancelSleepTimer()
        preferredSpeed = 1.0f
        currentWork = null
        lastErrorMessage = null
        tickerJob?.cancel()
        tickerJob = null
        player?.stop()
        player?.clearMediaItems()
        player?.setWakeMode(C.WAKE_MODE_NONE)
        _state.value = null
        releaseSession()
        appContext.stopService(Intent(appContext, AudioPlaybackService::class.java))
    }

    /**
     * 视频起播前调用：立即暂停音声（「看视频会中断」），保留会话状态，
     * 视频关闭后仍可从迷你栏一键续播。
     */
    fun stopForVideo() {
        val exo = player ?: return
        if (exo.isPlaying || exo.playWhenReady) {
            exo.pause()
            syncFromPlayer()
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        val created = ExoPlayer.Builder(appContext)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(SEEK_BACK_MS)
            .setSeekForwardIncrementMs(SEEK_FORWARD_MS)
            .build()
            .apply { addListener(playerListener) }
        player = created
        attachSession(created)
        return created
    }

    private fun attachSession(exo: ExoPlayer) {
        val bridge = BackgroundSessionPlayer(exo, appContext.getString(com.raven.app.core.media.R.string.raven_private_media_title))
        sessionPlayer = bridge
        val sessionBuilder = MediaSession.Builder(appContext, bridge)
            .setId("raven_audio_${System.identityHashCode(this)}")
            .setSessionActivity(buildAudioSessionActivity(appContext))
            .setMediaButtonPreferences(buildAudioMediaButtonSpecs().toCommandButtons(appContext))
        val resolvedBitmapLoader = artworkBitmapLoader ?: resolveSharedMediaBitmapLoader()
        if (resolvedBitmapLoader != null) {
            sessionBuilder.setBitmapLoader(CacheBitmapLoader(resolvedBitmapLoader))
        }
        val session = sessionBuilder.build()
        mediaSession = session
        settingsJob?.cancel()
        settingsJob = scope.launch {
            val settingsFlow = privateLibrary?.let { access ->
                combine(settingsDataStore.settings, access.observe()) { settings, _ -> settings }
            } ?: settingsDataStore.settings
            settingsFlow.collect { settings ->
                presentationSettings = settings
                val work = currentWork ?: return@collect
                if (!allowsPlayback(work)) {
                    stop()
                    return@collect
                }
                updateSessionPresentation()
            }
        }
    }

    private fun updateSessionPresentation(explicitIndex: Int? = null) {
        val work = currentWork ?: return
        val bridge = sessionPlayer ?: return
        if (redactPresentation(work)) {
            bridge.setPresentation(MediaMetadata.EMPTY, privateMetadata = true)
            return
        }
        val index = (explicitIndex ?: player?.currentMediaItemIndex ?: 0)
            .coerceIn(0, (work.streams.size - 1).coerceAtLeast(0))
        val trackTitle = work.trackLabels.getOrNull(index)?.takeIf { it.isNotBlank() } ?: work.title
        val artist = if (trackTitle == work.title) work.siteId.value else work.title
        val presentation = resolveMediaSessionPresentation(
            title = trackTitle,
            artist = artist,
            artworkUrl = work.coverUrl,
            privatePlaceholderTitle = appContext.getString(com.raven.app.core.media.R.string.raven_private_media_title),
            redacted = false,
        )
        bridge.setPresentation(
            MediaMetadata.Builder()
                .setTitle(presentation.title)
                .setArtist(presentation.artist)
                .setArtworkUri(presentation.artworkUriString?.let(::playbackArtworkUri))
                .build(),
            privateMetadata = false,
        )
    }

    private fun allowsPlayback(work: AudioWorkPlayback): Boolean = privateLibrary == null ||
        privateLibrary.snapshot()?.allowsMedia(work.siteId, work.mediaId) == true

    private fun redactPresentation(work: AudioWorkPlayback): Boolean {
        val settings = presentationSettings ?: return true
        return settingsDataStore.isIncognitoForSite(work.siteId) || settings.shouldRedactPlaybackMetadata(
            siteId = work.siteId,
            safeCoverMode = safeCoverMode,
            mediaHiddenByPrivateLibrary = privateLibrary != null &&
                privateLibrary.snapshot(includeUnlocked = false)?.allowsMedia(work.siteId, work.mediaId) != true,
            launcherDisguised = DownloadNotifications.isLauncherDisguised(appContext),
        )
    }

    private fun startAudioService() {
        if (serviceStartPending) return
        serviceStartPending = true
        try {
            appContext.startService(
                Intent(appContext, AudioPlaybackService::class.java)
                    .setAction(AudioPlaybackService.ACTION_START_AUDIO),
            )
        } catch (error: IllegalStateException) {
            RavenLog.w("AudioPlayback", "Could not start audio service", error)
        } catch (error: SecurityException) {
            RavenLog.w("AudioPlayback", "Could not start audio service", error)
        } finally {
            serviceStartPending = false
        }
    }

    private fun releaseSession() {
        settingsJob?.cancel()
        settingsJob = null
        presentationSettings = null
        sessionPlayer = null
        mediaSession?.release()
        mediaSession = null
        player?.removeListener(playerListener)
        player?.release()
        player = null
    }

    private fun syncFromPlayer(forceSave: Boolean = false) {
        val exo = player ?: return
        val work = currentWork ?: return
        val index = exo.currentMediaItemIndex.coerceIn(0, (work.streams.size - 1).coerceAtLeast(0))
        val duration = exo.duration.takeIf { it > 0L } ?: 0L
        val snapshot = AudioPlaybackState(
            siteId = work.siteId,
            mediaId = work.mediaId,
            workUrl = work.workUrl,
            title = work.title,
            coverUrl = work.coverUrl,
            trackLabels = work.trackLabels,
            currentTrackIndex = index,
            isPlaying = exo.isPlaying,
            isBuffering = exo.playbackState == Player.STATE_BUFFERING && exo.playWhenReady,
            positionMs = exo.currentPosition.coerceAtLeast(0L),
            durationMs = duration,
            speed = exo.playbackParameters.speed,
            errorMessage = lastErrorMessage,
            repeatMode = _repeatMode.value,
            isEnded = exo.playbackState == Player.STATE_ENDED,
            queueToken = work.queueToken,
        )
        _state.value = snapshot
        recordProgress(snapshot, forceSave)
        restartTickerIfNeeded(exo)
    }

    private fun recordProgress(snapshot: AudioPlaybackState, force: Boolean = false) {
        if (settingsDataStore.isIncognitoForSite(snapshot.siteId)) return
        if (privateLibrary != null && privateLibrary.snapshot()?.allowsMedia(snapshot.siteId, snapshot.mediaId) != true) return
        progressRecorder.record(snapshot, force)
    }

    private fun restartTickerIfNeeded(exo: ExoPlayer) {
        val needsTicker = exo.isPlaying || (exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING)
        if (needsTicker && tickerJob?.isActive != true) {
            tickerJob = scope.launch {
                while (isActive && (exo.isPlaying || (exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING))) {
                    _state.value?.copy(positionMs = exo.currentPosition.coerceAtLeast(0L))?.let { snapshot ->
                        _state.value = snapshot
                        recordProgress(snapshot)
                    }
                    delay(POSITION_POLL_MS)
                }
            }
        }
    }

    companion object {
        const val MIN_SPEED: Float = 0.5f
        const val MAX_SPEED: Float = 3.0f
        const val MIN_SLEEP_MINUTES: Int = 1
        const val MAX_SLEEP_MINUTES: Int = 180
        const val SEEK_BACK_MS: Long = 10_000L
        const val SEEK_FORWARD_MS: Long = 30_000L
        /**
         * Privacy-safe Intent extra instructing `MainActivity` to open the currently playing
         * audio work from [AudioPlaybackController.state] after passing app-lock & private-library
         * gates (never embeds sensitive title, URL, siteId, or mediaId into the Intent).
         */
        const val EXTRA_OPEN_ACTIVE_AUDIO_WORK: String = "com.raven.app.extra.OPEN_ACTIVE_AUDIO_WORK"
        private const val POSITION_POLL_MS: Long = 500L
        private const val SLEEP_TIMER_POLL_MS: Long = 1_000L
        internal const val AUDIO_SESSION_ACTIVITY_REQUEST_CODE: Int = 1001
    }
}

private fun buildAudioMediaSource(
    transportFactory: MediaTransportDataSourceFactory,
    request: AudioWorkPlayback,
    index: Int,
    stream: VideoStream,
): MediaSource {
    val mimeHint = transportFactory.resolveMimeTypeHint(request.siteId, stream.url, stream.mimeTypeHint)
    val label = request.trackLabels.getOrNull(index)?.takeIf { it.isNotBlank() }
        ?: if (request.streams.size > 1) "音轨 ${index + 1}" else request.title
    val item = MediaItem.Builder()
        .setUri(stream.url.toUri())
        .setMediaId("${request.mediaId}:$index")
        .setMimeType(mimeHint)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(label)
                .setArtist(request.title)
                .setArtworkUri(playbackArtworkUri(request.coverUrl))
                .build(),
        )
        .build()
    val factory = transportFactory.createFactory(request.siteId, stream.headers)
    val isHls = stream.isHls || mimeHint == MimeTypes.APPLICATION_M3U8
    return if (isHls) {
        HlsMediaSource.Factory(factory)
            .setAllowChunklessPreparation(true)
            .createMediaSource(item)
    } else {
        DefaultMediaSourceFactory(factory).createMediaSource(item)
    }
}

private fun buildAudioSessionActivity(appContext: Context): PendingIntent {
    val launch = Intent(Intent.ACTION_MAIN)
        .setClassName(appContext.packageName, "com.raven.app.MainActivity")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK, true)
    return PendingIntent.getActivity(
        appContext,
        AudioPlaybackController.AUDIO_SESSION_ACTIVITY_REQUEST_CODE,
        launch,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

internal fun normalizeAudioSleepMinutes(minutes: Int): Int? =
    minutes.takeIf { it in AudioPlaybackController.MIN_SLEEP_MINUTES..AudioPlaybackController.MAX_SLEEP_MINUTES }

internal fun computeAudioSleepRemainingMs(deadlineElapsedMs: Long, nowElapsedMs: Long): Long =
    (deadlineElapsedMs - nowElapsedMs).coerceAtLeast(0L)

internal fun shouldPauseOnAudioTrackTransition(
    reason: Int,
    stopAfterCurrentTrack: Boolean,
): Boolean = stopAfterCurrentTrack && (
    reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
    )

internal fun shouldClearStopAfterTrackOnPlaybackState(
    playbackState: Int,
    stopAfterCurrentTrack: Boolean,
): Boolean = stopAfterCurrentTrack && playbackState == Player.STATE_ENDED

/**
 * Privacy redaction contract for audio playback notifications & lockscreen metadata,
 * aligned with `RavenUpdateNotifications` (app lock, incognito, screen-secure, Boss Key / decoy,
 * or private-library hidden media all strip work title, artist, and artwork URI).
 */
fun shouldRedactAudioNotification(
    appLockEnabled: Boolean,
    incognitoMode: Boolean,
    privacyScreenSecure: Boolean,
    safeCoverMode: Boolean,
    mediaHiddenByPrivateLibrary: Boolean = false,
    launcherDisguised: Boolean = false,
): Boolean = appLockEnabled ||
    incognitoMode ||
    privacyScreenSecure ||
    safeCoverMode ||
    mediaHiddenByPrivateLibrary ||
    launcherDisguised

internal fun AppSettings.shouldRedactPlaybackMetadata(
    siteId: SiteId?,
    safeCoverMode: Boolean = false,
    mediaHiddenByPrivateLibrary: Boolean = false,
    launcherDisguised: Boolean = false,
): Boolean = shouldRedactAudioNotification(
    appLockEnabled = appLockEnabled,
    incognitoMode = isIncognitoForSite(siteId),
    privacyScreenSecure = privacyScreenSecure,
    safeCoverMode = safeCoverMode,
    mediaHiddenByPrivateLibrary = mediaHiddenByPrivateLibrary,
    launcherDisguised = launcherDisguised,
)
