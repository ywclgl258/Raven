package com.raven.app.feature.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SeriesSkipRuleRepository
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.media.cast.LanCastDevice
import com.raven.app.core.media.cast.LanCastManager
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.media.playback.ExternalSubtitleLoadResult
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Reactive ViewModel orchestrating video playback. Media resolution, personal-library state and
 * watch-progress persistence are delegated to [PlayerMediaLoader], [PlayerLibraryCoordinator] and
 * [PlayerProgressPolicy]; this class owns the UI contract, transport controls, speed precedence,
 * sleep timer/queue/cast delegation and the foreground ticker.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModel internal constructor(
    initialArgs: PlayerLaunchArgs? = null,
    private val playback: PlayerPlaybackPort,
    private val playbackQueueStore: PlaybackQueueStore,
    private val mediaLoader: PlayerMediaLoader,
    private val library: PlayerLibraryCoordinator,
    private val progressPolicy: PlayerProgressPolicy,
    private val preferencesRepository: PreferencesRepository,
    private val session: PlayerSessionState,
    private val lanCastManager: LanCastManager? = null,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val seriesSkipRuleRepository: SeriesSkipRuleRepository? = null,
) : ViewModel() {

    private val activeTarget = session.activeTarget
    private val localState = session.localState
    private val effectivePlaybackPrefs = session.effectivePlaybackPrefs
    private val latestAppSettings = session.latestAppSettings

    /** LAN cast + external player handoff (see [PlayerCastController]). */
    private val castController = PlayerCastController(
        castManager = lanCastManager,
        scope = viewModelScope,
        localState = localState,
        state = { uiState.value },
        currentStreamUrl = {
            playback.state.value.currentStream?.url?.takeIf { it.startsWith("http", ignoreCase = true) }
        },
        fallbackUrl = { activeTarget.value?.url?.takeIf { it.startsWith("http", ignoreCase = true) } },
        pausePlayback = { playback.pause() },
        message = { text -> session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage(text)) },
        currentSource = {
            val state = uiState.value
            playback.currentLanCastSource(state.siteId, state.mediaId)
        },
        onBeforeExternalLaunch = {
            session.sideEffects.tryEmit(PlayerSideEffect.SuppressAutoPipOnce)
        },
    )

    /** Sleep timer (see [PlayerSleepTimer]). */
    private val sleepTimer = PlayerSleepTimer(
        scope = viewModelScope,
        backgroundScope = { session.backgroundScope },
        dispatchers = session.dispatchers,
        elapsedRealtime = session.elapsedRealtimeMs,
        localState = localState,
        activeTarget = { activeTarget.value },
        pausePlayback = { playback.pause() },
        persistProgress = progressPolicy::persist,
        notice = session::postNotice,
        emitSideEffect = { effect -> session.sideEffects.tryEmit(effect) },
    )

    /** Queue switching + auto-continue countdown (see [PlayerQueueController]). */
    private val queueController = PlayerQueueController(
        store = playbackQueueStore,
        scope = viewModelScope,
        activeTarget = { activeTarget.value },
        localState = localState,
        settings = { latestAppSettings.value },
        engine = { playback.state.value },
        elapsedRealtime = session.elapsedRealtimeMs,
        openArgs = { args, forceReload -> open(args, forceReload = forceReload) },
        canOpenItem = { item -> canOpenMedia(item.siteId, item.id) },
        persistProgress = progressPolicy::persist,
        emitSideEffect = { effect -> session.sideEffects.tryEmit(effect) },
        notice = session::postNotice,
    )

    val sideEffects: SharedFlow<PlayerSideEffect> = session.sideEffects.asSharedFlow()
    val seekPreviewFrame: StateFlow<Bitmap?> get() = mediaLoader.seekPreviewFrame

    private var loadJob: Job? = null
    private var subtitleJob: Job? = null
    val externalSubtitle get() = playback.externalSubtitle
    private val _subtitleOffsetMs = MutableStateFlow(0)
    val subtitleOffsetMs = _subtitleOffsetMs.asStateFlow()

    val uiState = combine(
        activeTarget,
        localState,
        library.bindings,
        preferencesRepository.settings,
        combine(playback.state, playbackQueueStore.currentSession) { engine, queue -> engine to queue },
    ) { target, local, personal, appSettings, (engine, queueSession) ->
        buildPlayerUiState(
            target = target,
            local = local,
            personal = personal,
            appSettings = appSettings,
            engine = engine,
            queueSession = queueSession,
            tagDictionary = library.tagDictionary,
            matchesBlockedTerm = library::matchesBlockedTerm,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = PlayerUiState(),
    )

    val progressState = combine(activeTarget, playback.state) { target, engine ->
        val matches = engine.isInitialized && target != null &&
            engine.siteId == target.siteId && engine.mediaId == target.mediaId
        if (matches) {
            PlayerProgressSnapshot(
                positionMs = engine.positionMs,
                bufferedPositionMs = engine.bufferedPositionMs,
                durationMs = engine.durationMs,
            )
        } else {
            PlayerProgressSnapshot()
        }
    }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = PlayerProgressSnapshot(),
        )

    /**
     * Structural player state with high-frequency `positionMs` / `bufferedPositionMs` zeroed out
     * so playback ticks only update the active scrubber overlay and never recompose the screen.
     */
    val structuralUiState = uiState
        .map { state ->
            state.copy(
                positionMs = 0L,
                bufferedPositionMs = 0L,
            )
        }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = PlayerUiState(),
        )

    init {
        session.bindScope(viewModelScope)
        mediaLoader.startEngineObservation(onEnded = queueController::maybeStartCountdown)
        observeAppSettingsSync()
        observeEffectiveSpeedSync()
        observeSkipRuleSync()
        if (initialArgs != null) {
            open(initialArgs)
        }
    }

    fun currentPlayer() = playback.currentPlayer()

    fun pipAspectRatioPair(): Pair<Int, Int>? = playback.pipAspectRatioPair()

    private fun canOpenMedia(siteId: SiteId, mediaId: String): Boolean =
        privateLibrary == null || privateLibrary.snapshot()?.allowsMedia(siteId, mediaId) == true

    /**
     * Opens or switches to [args] in-place (zero unbounded Activity stacking).
     * Flushes watch progress for the previous video, resets per-video transient state, and preserves
     * any session-level [PlayerUiState.sessionUserSpeed] override.
     */
    fun open(args: PlayerLaunchArgs, forceReload: Boolean = false) {
        openInternal(args = args, forceReload = forceReload, flushSameTargetFirst = false)
    }

    private fun openInternal(
        args: PlayerLaunchArgs,
        forceReload: Boolean,
        flushSameTargetFirst: Boolean,
    ) {
        if (!canOpenMedia(args.siteId, args.mediaId)) {
            queueController.switchInFlightKey = null
            session.postNotice("请先解锁私密空间")
            return
        }
        val current = activeTarget.value
        if (!forceReload && current != null && current == args && localState.value.loadError == null) {
            return
        }

        queueController.clearCountdown()
        val previousTarget = current
        val switchingMedia = previousTarget != null && previousTarget.compositeKey != args.compositeKey
        // Switching in place must stop the old source and clear stale errors immediately; otherwise
        // a failed old video pollutes the new loading card or triggers an expired-stream race.
        if (switchingMedia) {
            playback.pause()
            playback.clearLoop()
            playback.clearPlaybackError()
            _subtitleOffsetMs.value = 0
            castController.stop(showMessage = false)
        }
        loadJob?.cancel()
        subtitleJob?.cancel()
        mediaLoader.cancelPendingWork()

        val pendingQueueSwitch = queueController.switchInFlightKey

        loadJob = viewModelScope.launch {
            if (previousTarget != null && (switchingMedia || flushSameTargetFirst)) {
                try {
                    progressPolicy.flush(previousTarget)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (error: Exception) {
                    RavenLog.w("Player", "Unable to save previous playback progress (${error.javaClass.simpleName})")
                }
            }
            mediaLoader.closeSeekPreview()
            progressPolicy.reset()

            val normalizedArgs = mediaLoader.normalizeArgs(args)
            if (!canOpenMedia(normalizedArgs.siteId, normalizedArgs.mediaId)) {
                queueController.switchInFlightKey = null
                session.postNotice("请先解锁私密空间")
                return@launch
            }
            val siteDisplay = mediaLoader.siteDisplayName(normalizedArgs.siteId)
            if (previousTarget?.siteId != normalizedArgs.siteId) {
                effectivePlaybackPrefs.value = PlaybackPreferences(siteId = normalizedArgs.siteId)
            }
            activeTarget.value = normalizedArgs
            localState.update { state ->
                state.copy(
                    isLoadingDetail = true,
                    detail = null,
                    loadError = null,
                    requiresAuth = false,
                    siteDisplayName = siteDisplay,
                    isTemporarySpeedActive = false,
                    isTemporarySpeedLocked = false,
                    resumedFromMs = null,
                    hasSeekPreview = false,
                    localNotice = null,
                    isRefreshingExpiredStream = false,
                    autoFullscreenTriggeredForKey = null,
                    activeCastDevice = null,
                    activeSkipRule = if (switchingMedia) null else state.activeSkipRule,
                    activeSkipSeriesKey = if (switchingMedia) "" else state.activeSkipSeriesKey,
                    activeSkipPrompt = null,
                    dismissedIntroForKey = if (switchingMedia) null else state.dismissedIntroForKey,
                    dismissedOutroForKey = if (switchingMedia) null else state.dismissedOutroForKey,
                    autoSkippedIntroForKey = if (switchingMedia) null else state.autoSkippedIntroForKey,
                )
            }
            if (previousTarget != null && previousTarget.compositeKey != normalizedArgs.compositeKey) {
                session.sideEffects.tryEmit(PlayerSideEffect.ActiveMediaChanged(normalizedArgs))
            }
            try {
                mediaLoader.load(normalizedArgs)
                if (!latestAppSettings.value.isIncognitoForSite(normalizedArgs.siteId) && localState.value.loadError == null) {
                    activeTarget.value?.let { loadExternalSubtitle(it, null) }
                }
            } finally {
                if (queueController.switchInFlightKey == pendingQueueSwitch) {
                    queueController.switchInFlightKey = null
                }
            }
        }
    }

    fun retryLoad() {
        val target = activeTarget.value ?: return
        // The previous failure must stop looking like the current state while the retry loads.
        playback.clearPlaybackError()
        // P1-V8: Route retry through the single active loadJob to prevent concurrent open() races.
        openInternal(
            args = target.copy(startPositionMs = null),
            forceReload = true,
            flushSameTargetFirst = true,
        )
    }

    // ---- Foreground Lifecycle Ticker (strictly bound to repeatOnLifecycle(STARTED)) ----

    /**
     * Runs active playback polling ONLY while the calling coroutine is active (bind via
     * `repeatOnLifecycle(Lifecycle.State.STARTED)` in Compose — zero background idle polling).
     */
    suspend fun runForegroundTicker() = coroutineScope {
        // STARTED owns deadline evaluation again; the ON_STOP fallback watcher must stand down.
        onForegroundResumed()

        val loopAndPositionJob = launch {
            while (isActive) {
                val engine = playback.state.value
                if (engine.isInitialized) {
                    playback.evaluateLoopTick()
                }
                val intervalMs = if (engine.isPlaying || engine.loopRange.isActive) {
                    LOOP_TICK_MS
                } else {
                    IDLE_FOREGROUND_TICK_MS
                }
                delay(intervalMs)
            }
        }

        val stallAndSleepJob = launch {
            while (isActive) {
                delay(STALL_AND_SLEEP_TICK_MS)
                val engine = playback.state.value
                if (engine.isInitialized && !engine.isOffline && !engine.isLocal) {
                    playback.evaluateStallTick()
                }
                evaluateSleepTimerTick()
                evaluateAutoContinueTick()
                evaluateSkipRuleTick()
            }
        }

        val progressSaveJob = launch {
            while (isActive) {
                delay(PROGRESS_SAVE_INTERVAL_MS)
                val target = activeTarget.value
                if (target != null && playback.state.value.isPlaying) {
                    runCatching { progressPolicy.persist(target, force = false) }
                }
            }
        }

        loopAndPositionJob.join()
        stallAndSleepJob.join()
        progressSaveJob.join()
    }

    /**
     * Called on Activity `ON_STOP`. Flushes watch progress immediately and pauses playback when
     * backgrounded outside Picture-in-Picture mode.
     *
     * [keepBackgroundAudio] mirrors the app preference but callers may override it with the
     * outcome of a foreground-service handoff. When audio continues in the background this also
     * marks the auto-fullscreen trigger for the current target so returning to the player (or a
     * later manual play) cannot pop a surprise fullscreen request.
     */
    fun onBackgrounded(
        isInPipMode: Boolean,
        keepBackgroundAudio: Boolean = latestAppSettings.value.backgroundAudioPlayback,
    ) {
        val target = activeTarget.value
        val playingWhenLeaving = playback.state.value.isPlaying
        val playbackIntentActive = playingWhenLeaving || playback.state.value.playWhenReady
        if (!isInPipMode && !keepBackgroundAudio) {
            playback.pause()
        }
        if (!isInPipMode && keepBackgroundAudio && playbackIntentActive && target != null) {
            localState.update { it.copy(autoFullscreenTriggeredForKey = target.compositeKey) }
        }
        // With background audio (or PiP) the foreground ticker is cancelled by ON_STOP while
        // playback keeps running, so the sleep deadline needs its own armed job.
        sleepTimer.armBackground(playbackContinuesInBackground = isInPipMode || (keepBackgroundAudio && playbackIntentActive))
        if (target != null) {
            progressPolicy.persistAsync(target)
        }
    }

    /**
     * Called whenever the foreground ticker (re)starts, i.e. the screen is back in `STARTED`.
     * The foreground `stallAndSleepJob` owns deadline evaluation from here on, so the background
     * fallback must be disarmed to avoid two competing evaluators.
     */
    fun onForegroundResumed() {
        sleepTimer.disarm()
    }

    // ---- Transport Controls ----

    fun play() {
        if (playback.state.value.isEnded) queueController.clearCountdown()
        playback.play()
    }

    fun pause() {
        playback.pause()
        val target = activeTarget.value ?: return
        progressPolicy.persistAsync(target)
    }

    fun togglePlayPause() {
        if (playback.state.value.isEnded) queueController.clearCountdown()
        val wasPlaying = playback.state.value.isPlaying
        playback.togglePlayPause()
        if (wasPlaying) {
            val target = activeTarget.value ?: return
            progressPolicy.persistAsync(target)
        }
    }

    fun seekTo(positionMs: Long) {
        if (playback.state.value.isEnded) queueController.clearCountdown()
        activeTarget.value?.compositeKey?.let(progressPolicy::markUserSeeked)
        val hadActiveLoop = playback.state.value.loopRange.isActive
        playback.seekTo(positionMs)
        if (hadActiveLoop && !playback.state.value.loopRange.isActive) {
            session.postNotice("已跳出循环区间，A-B 循环已自动清除")
        }
        evaluateSkipRuleTick()
    }

    fun seekBy(deltaMs: Long) {
        activeTarget.value?.compositeKey?.let(progressPolicy::markUserSeeked)
        val hadActiveLoop = playback.state.value.loopRange.isActive
        playback.seekBy(deltaMs)
        if (hadActiveLoop && !playback.state.value.loopRange.isActive) {
            session.postNotice("已跳出循环区间，A-B 循环已自动清除")
        }
        evaluateSkipRuleTick()
    }

    fun seekByConfiguredStep(forward: Boolean) {
        val stepSeconds = effectivePlaybackPrefs.value.seekStepSeconds.coerceIn(1, 120)
        val deltaMs = stepSeconds * 1_000L * if (forward) 1L else -1L
        seekBy(deltaMs)
    }

    // ---- Speed Precedence (Session User Speed > Per-Site Default Speed) ----

    fun setSessionSpeed(speed: Float) {
        val clamped = speed.coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        localState.update {
            it.copy(
                sessionUserSpeed = clamped,
                isTemporarySpeedActive = false,
                isTemporarySpeedLocked = false,
            )
        }
        playback.setPlaybackSpeed(clamped)
    }

    fun resetSessionSpeedToDefault() {
        val fallback = effectivePlaybackPrefs.value.defaultSpeed
            .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        localState.update {
            it.copy(
                sessionUserSpeed = null,
                isTemporarySpeedActive = false,
                isTemporarySpeedLocked = false,
            )
        }
        playback.setPlaybackSpeed(fallback)
    }

    fun startTemporarySpeed() {
        val tempSpeed = effectivePlaybackPrefs.value.longPressSpeed
            .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        localState.update {
            it.copy(
                isTemporarySpeedActive = true,
                isTemporarySpeedLocked = false,
                temporarySpeedValue = tempSpeed,
            )
        }
        playback.setPlaybackSpeed(tempSpeed)
    }

    fun updateTemporarySpeed(speed: Float) {
        val local = localState.value
        if (!local.isTemporarySpeedActive) return
        val clamped = speed.coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        if (abs(local.temporarySpeedValue - clamped) < 0.01f) return
        localState.update { it.copy(temporarySpeedValue = clamped) }
        playback.setPlaybackSpeed(clamped)
    }

    fun lockTemporarySpeed() {
        val local = localState.value
        if (!local.isTemporarySpeedActive || local.isTemporarySpeedLocked) return
        localState.update { it.copy(isTemporarySpeedLocked = true) }
    }

    fun unlockTemporarySpeed() {
        val local = localState.value
        if (!local.isTemporarySpeedActive && !local.isTemporarySpeedLocked) return
        val restored = (local.sessionUserSpeed ?: effectivePlaybackPrefs.value.defaultSpeed)
            .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        localState.update {
            it.copy(
                isTemporarySpeedActive = false,
                isTemporarySpeedLocked = false,
            )
        }
        playback.setPlaybackSpeed(restored)
    }

    fun stopTemporarySpeed() {
        val local = localState.value
        if (!local.isTemporarySpeedActive || local.isTemporarySpeedLocked) return
        val restored = (local.sessionUserSpeed ?: effectivePlaybackPrefs.value.defaultSpeed)
            .coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
        localState.update { it.copy(isTemporarySpeedActive = false) }
        playback.setPlaybackSpeed(restored)
    }

    fun setVolumeBoostPercent(percent: Int) {
        val clamped = percent.coerceIn(AppSettings.MIN_VOLUME_BOOST_PERCENT, AppSettings.MAX_VOLUME_BOOST_PERCENT)
        latestAppSettings.update { it.copy(volumeBoostPercent = clamped) }
        playback.setVolumeBoostPercent(clamped)
        viewModelScope.launch {
            preferencesRepository.setVolumeBoostPercent(clamped)
        }
    }

    fun updateSubtitleAppearance(
        sizePercent: Int,
        bottomPercent: Int,
        strokeAlpha: Float = latestAppSettings.value.subtitleStrokeAlpha,
    ) {
        val fontScale = (sizePercent / 100f).coerceIn(
            AppSettings.MIN_SUBTITLE_FONT_SCALE,
            AppSettings.MAX_SUBTITLE_FONT_SCALE,
        )
        val bottomFraction = (bottomPercent / 100f).coerceIn(
            AppSettings.MIN_SUBTITLE_BOTTOM_MARGIN_FRACTION,
            AppSettings.MAX_SUBTITLE_BOTTOM_MARGIN_FRACTION,
        )
        val alpha = strokeAlpha.coerceIn(
            AppSettings.MIN_SUBTITLE_STROKE_ALPHA,
            AppSettings.MAX_SUBTITLE_STROKE_ALPHA,
        )
        latestAppSettings.update {
            it.copy(
                subtitleFontScale = fontScale,
                subtitleBottomMarginFraction = bottomFraction,
                subtitleStrokeAlpha = alpha,
            )
        }
        viewModelScope.launch {
            preferencesRepository.setSubtitleFontScale(fontScale)
            preferencesRepository.setSubtitleBottomMarginFraction(bottomFraction)
            preferencesRepository.setSubtitleStrokeAlpha(alpha)
        }
    }

    fun updateDefaultResizeMode(mode: VideoResizeMode) {
        latestAppSettings.update { it.copy(defaultResizeMode = mode.name) }
        viewModelScope.launch {
            preferencesRepository.setDefaultResizeMode(mode.name)
        }
    }

    fun setActiveSheetOpen(open: Boolean) {
        session.activeSheetOpen.value = open
    }

    // ---- Stream Selection ----

    fun selectStream(stream: VideoStream, saveAsSiteDefault: Boolean = false) {
        val current = playback.state.value.currentStream
        if (current?.url == stream.url && current.quality == stream.quality) return
        val label = stream.label.ifBlank { stream.quality }
        playback.switchStream(stream, preservePosition = true, notice = "已切换至 $label")
        if (saveAsSiteDefault) {
            val qualityKey = stream.quality.ifBlank { stream.label }
            updateSitePlaybackPreferences { it.copy(preferredQuality = qualityKey) }
        }
    }

    fun selectAudioTrack(groupIndex: Int, trackIndex: Int) {
        playback.selectAudioTrack(groupIndex, trackIndex)
        session.postNotice("已切换音轨")
    }

    fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int) {
        playback.selectSubtitleTrack(groupIndex, trackIndex)
        session.postNotice("已开启字幕")
    }

    fun disableSubtitles() {
        playback.disableSubtitles()
        session.postNotice("已关闭字幕")
    }

    fun selectExternalSubtitle() = playback.selectExternalSubtitle()

    fun setSubtitleOffsetSeconds(seconds: Float) {
        val steps = (seconds * 20f).roundToInt().coerceIn(-200, 200)
        _subtitleOffsetMs.value = steps * 50
    }

    fun adjustSubtitleOffsetMs(deltaMs: Int) {
        val next = (_subtitleOffsetMs.value + deltaMs).coerceIn(-10_000, 10_000)
        _subtitleOffsetMs.value = next
    }

    fun loadPickedSubtitle(targetKey: String, uri: Uri) {
        val target = activeTarget.value?.takeIf { it.compositeKey == targetKey } ?: return
        loadExternalSubtitle(target, uri)
    }

    fun removeExternalSubtitle() {
        val target = activeTarget.value ?: return
        subtitleJob?.cancel()
        subtitleJob = viewModelScope.launch {
            playback.removeExternalSubtitle(target.siteId, target.mediaId, forget = !latestAppSettings.value.incognitoMode)
            _subtitleOffsetMs.value = 0
        }
    }

    private fun loadExternalSubtitle(target: PlayerLaunchArgs, uri: Uri?) {
        subtitleJob?.cancel()
        subtitleJob = viewModelScope.launch {
            val result = playback.loadExternalSubtitle(
                target.siteId,
                target.mediaId,
                uri,
                remember = !latestAppSettings.value.incognitoMode,
            )
            if (activeTarget.value?.compositeKey != target.compositeKey) return@launch
            val message = when (result) {
                ExternalSubtitleLoadResult.LOADED -> if (uri == null) null else "已加载本地字幕"
                ExternalSubtitleLoadResult.SESSION_ONLY -> "已加载本地字幕，文件授权仅在本次播放有效"
                ExternalSubtitleLoadResult.UNSUPPORTED -> "无法读取字幕内容，请选择有效的 SRT、VTT、ASS 或 SSA 文件"
                ExternalSubtitleLoadResult.UNAVAILABLE -> "字幕文件无法访问，请重新选择"
                ExternalSubtitleLoadResult.IGNORE -> null
            }
            if (message != null) session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage(message))
        }
    }

    // ---- A-B Loop ----

    fun setLoopA(positionMs: Long = currentPlaybackPositionMs()) {
        val updated = playback.setLoopStart(positionMs)
        session.postNotice("已设 A 点 ${RavenFormatters.formatDurationMs(updated.startMs)}")
    }

    fun setLoopB(positionMs: Long = currentPlaybackPositionMs()): Boolean {
        return try {
            val updated = playback.setLoopEnd(positionMs)
            session.postNotice(
                "A-B 循环已开启 (${RavenFormatters.formatDurationMs(updated.startMs)} - " +
                    "${RavenFormatters.formatDurationMs(updated.endMs)})",
            )
            true
        } catch (error: IllegalArgumentException) {
            val msg = error.message ?: "B 点需要比 A 点至少晚 1 秒"
            session.postNotice(msg)
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage(msg))
            false
        }
    }

    fun clearLoop() {
        if (!playback.state.value.loopRange.hasStart) return
        playback.clearLoop()
        session.postNotice("已清除 A-B 循环")
    }

    fun jumpToLoopStart() {
        val startMs = playback.state.value.loopRange.startMs
        if (startMs >= 0L) {
            playback.seekTo(startMs)
        }
    }

    // ---- Sleep Timer (monotonic elapsedRealtime()) ----

    fun setSleepTimerMinutes(minutes: Int): Boolean = sleepTimer.setMinutes(minutes)

    fun cancelSleepTimer() = sleepTimer.cancel()

    /** Evaluates the monotonic sleep timer against [nowElapsedMs]. */
    fun evaluateSleepTimerTick(nowElapsedMs: Long = session.elapsedRealtimeMs()): Boolean =
        sleepTimer.evaluateTick(nowElapsedMs)

    fun setLocked(locked: Boolean) {
        localState.update { it.copy(isLocked = locked) }
    }

    fun toggleLock() {
        localState.update { it.copy(isLocked = !it.isLocked) }
    }

    fun setFullscreenState(fullscreen: Boolean) {
        localState.update { it.copy(isFullscreen = fullscreen) }
    }

    fun clearNotice() {
        localState.update { it.copy(localNotice = null) }
        playback.clearNotice()
    }

    // ---- Seek Preview Decoding (Local & Complete Offline MP4) ----

    fun requestSeekPreviewFrame(positionMs: Long) = mediaLoader.requestSeekPreviewFrame(positionMs)

    fun clearSeekPreviewFrame() = mediaLoader.clearSeekPreviewFrame()

    // ---- Personal Library Actions (delegated to PlayerLibraryCoordinator) ----

    fun toggleWatchLater() = library.toggleWatchLater()

    fun setShelfMembership(shelfId: String, add: Boolean) = library.setShelfMembership(shelfId, add)

    fun createShelfAndAdd(name: String) = library.createShelfAndAdd(name)

    fun discoverCastDevices() = castController.discover()

    fun castCurrentVideo(device: LanCastDevice) = castController.cast(device)

    fun stopCast() = castController.stop()

    /** Synchronous relay teardown for Activity `onDestroy` (the VM survives config changes). */
    fun releaseLanCast() = castController.release()

    fun launchSystemExternalPlayer(): Boolean = castController.launchExternalPlayer()

    fun toggleFavorite() = library.toggleFavorite()

    fun enqueueDownload(stream: VideoStream? = null, groupName: String = "") =
        library.enqueueDownload(stream, groupName)

    // ---- Time Bookmarks CRUD ----

    fun addTimeBookmark(
        label: String,
        groupName: String = "",
        positionMs: Long = currentPlaybackPositionMs(),
        endPositionMs: Long? = null,
    ) {
        val durationMs = progressPolicy.currentEffectiveDurationMs()
        if (endPositionMs != null) {
            val range = VideoLoopRange(positionMs, endPositionMs)
            if (!range.isActive || (durationMs > 0L && !range.isValidFor(durationMs))) {
                session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("无法保存：A-B 区间超出有效播放范围"))
                return
            }
        }
        library.addTimeBookmark(
            label = label,
            groupName = groupName,
            positionMs = positionMs,
            durationMs = durationMs,
            endPositionMs = endPositionMs,
        )
    }

    fun updateTimeBookmark(
        bookmark: TimeBookmark,
        label: String,
        groupName: String,
    ) = library.updateTimeBookmark(bookmark, label, groupName)

    fun deleteTimeBookmark(bookmarkId: String) = library.deleteTimeBookmark(bookmarkId)

    fun jumpToTimeBookmark(bookmark: TimeBookmark) {
        val endMs = bookmark.endPositionMs
        if (endMs == null) {
            seekTo(bookmark.positionMs)
            return
        }
        val engine = playback.state.value
        if (engine.siteId != bookmark.siteId || engine.mediaId != bookmark.mediaId) return
        queueController.clearCountdown()
        val range = VideoLoopRange(bookmark.positionMs, endMs)
        if (playback.playLoop(range)) {
            session.postNotice("A-B 循环 · ${formatBookmarkPosition(range.startMs, range.endMs)}")
        } else {
            seekTo(bookmark.positionMs)
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("此片段超出有效播放范围，已跳到起点"))
        }
    }

    // ---- Local Like & Tag Subscription / Block ----

    fun toggleLike() = library.toggleLike()

    // ---- Tag chip actions（实现见 PlayerTagActions）----

    fun toggleTagSubscription(tag: TagRef) = library.toggleTagSubscription(tag)

    fun toggleTagFavorite(tag: TagRef) = library.toggleTagFavorite(tag)

    fun toggleTagBlocked(tag: TagRef) = library.toggleTagBlocked(tag)

    fun saveCustomTagTranslation(tag: TagRef, chineseName: String) =
        library.saveCustomTagTranslation(tag, chineseName)

    // ---- Per-Site Playback Preferences ----

    fun updateDefaultSpeedPreference(speed: Float) {
        val snapped = snapFloatToStep(speed, 0.25f, AppSettings.MIN_PLAYBACK_SPEED, AppSettings.MAX_PLAYBACK_SPEED)
        updateSitePlaybackPreferences { it.copy(defaultSpeed = snapped) }
    }

    fun updateLongPressSpeedPreference(speed: Float) {
        val snapped = snapFloatToStep(speed, 0.5f, 1.5f, PlayerSessionController.MAX_SPEED)
        updateSitePlaybackPreferences { it.copy(longPressSpeed = snapped) }
    }

    fun updateSeekStepSecondsPreference(seconds: Int) {
        val clamped = seconds.coerceIn(5, 60)
        updateSitePlaybackPreferences { it.copy(seekStepSeconds = clamped) }
    }

    fun updateGestureSensitivitySecondsPreference(seconds: Int) {
        val clamped = seconds.coerceIn(30, 180)
        updateSitePlaybackPreferences { it.copy(gestureSensitivitySeconds = clamped) }
    }

    fun updateAutoFullscreenPreference(enabled: Boolean) {
        updateSitePlaybackPreferences { it.copy(autoFullscreen = enabled) }
    }

    fun resetSitePlaybackPreferences() {
        val siteId = activeTarget.value?.siteId ?: return
        viewModelScope.launch {
            preferencesRepository.resetSitePlaybackPreferences(siteId)
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("已恢复该站点默认播放设置"))
        }
    }

    // ---- In-Place Related Video & Sequential Queue Switching ----

    fun selectRelatedVideo(item: MediaItem) {
        if (!item.kind.isVideo) return
        val nextArgs = PlayerLaunchArgs.fromMediaItem(
            item = item,
            autoplay = true,
            offlineOnly = false,
            queueToken = null,
        )
        open(nextArgs, forceReload = true)
    }

    /** Persists the global auto-continue preference (off by default). */
    fun updateAutoContinuePreference(enabled: Boolean) {
        latestAppSettings.update { it.copy(autoContinueQueue = enabled) }
        if (enabled) {
            queueController.maybeStartCountdown()
        } else {
            queueController.clearCountdown()
        }
        viewModelScope.launch {
            preferencesRepository.setAutoContinueQueue(enabled)
        }
    }

    /**
     * Selects any history/upcoming queue entry without stacking Activities. The queue index changes
     * atomically before [open] flushes the old watch progress and resolves the new media in-place.
     */
    fun selectQueueItem(index: Int): Boolean = queueController.select(index)

    fun removeQueueItem(index: Int): Boolean = queueController.remove(index)

    fun confirmAdvanceQueue(): Boolean = queueController.advance()

    fun cancelAutoContinueCountdown() = queueController.cancelCountdown()

    /** Evaluated only by [runForegroundTicker]; no background countdown coroutine is created. */
    fun evaluateAutoContinueTick(nowElapsedMs: Long = session.elapsedRealtimeMs()): Boolean =
        queueController.evaluateTick(nowElapsedMs)

    fun endQueue() = queueController.end()

    /**
     * Explicit progress flush helper (e.g., before closing the player or in unit tests).
     */
    suspend fun flushWatchProgress() {
        val target = activeTarget.value ?: return
        progressPolicy.flush(target)
    }

    fun currentPlaybackPositionMs(): Long = progressPolicy.currentPlaybackPositionMs()

    // ---- Local Offline Intro/Outro Skip Rule Engine ----

    fun saveSkipRule(
        introStartSeconds: Int,
        introEndSeconds: Int,
        outroDurationSeconds: Int,
        autoSkip: Boolean,
    ) {
        val repo = seriesSkipRuleRepository ?: return
        val target = activeTarget.value ?: return
        val seriesKey = localState.value.activeSkipSeriesKey.ifBlank {
            PlayerSkipRuleEngine.resolveSeriesKey(target.mediaId, target.title, localState.value.detail)
        }
        val introStartMs = (introStartSeconds.coerceAtLeast(0)) * 1_000L
        val introEndMs = if (introEndSeconds > introStartSeconds) introEndSeconds * 1_000L else 0L
        val outroMs = (outroDurationSeconds.coerceAtLeast(0)) * 1_000L

        if (introEndMs == 0L && outroMs == 0L) {
            clearSkipRule()
            return
        }
        val rule = SeriesSkipRule(
            siteId = target.siteId,
            seriesKey = seriesKey,
            introStartMs = introStartMs,
            introEndMs = introEndMs,
            outroStartMs = outroMs,
            autoSkip = autoSkip,
            updatedAt = session.clockMs(),
        )
        viewModelScope.launch(session.dispatchers.io) {
            runCatching { repo.saveRule(rule) }
                .onSuccess { saved ->
                    localState.update {
                        it.copy(
                            activeSkipRule = saved,
                            activeSkipSeriesKey = seriesKey,
                            dismissedIntroForKey = null,
                            dismissedOutroForKey = null,
                            autoSkippedIntroForKey = null,
                        )
                    }
                    session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("已保存本地跳过规则"))
                }
                .onFailure { err ->
                    session.sideEffects.tryEmit(
                        PlayerSideEffect.ShowMessage(err.message ?: "无法保存跳过规则"),
                    )
                }
        }
    }

    fun clearSkipRule() {
        val repo = seriesSkipRuleRepository ?: return
        val target = activeTarget.value ?: return
        val seriesKey = localState.value.activeSkipSeriesKey.ifBlank {
            PlayerSkipRuleEngine.resolveSeriesKey(target.mediaId, target.title, localState.value.detail)
        }
        viewModelScope.launch(session.dispatchers.io) {
            runCatching { repo.deleteRule(target.siteId, seriesKey) }
            localState.update {
                it.copy(
                    activeSkipRule = null,
                    activeSkipPrompt = null,
                    dismissedIntroForKey = null,
                    dismissedOutroForKey = null,
                    autoSkippedIntroForKey = null,
                )
            }
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("已清除该系列跳过规则"))
        }
    }

    fun executeSkipPrompt() {
        val target = activeTarget.value ?: return
        val prompt = localState.value.activeSkipPrompt ?: return
        localState.update {
            it.copy(
                activeSkipPrompt = null,
                dismissedIntroForKey = if (prompt.kind == SkipPromptKind.INTRO) target.compositeKey else it.dismissedIntroForKey,
                dismissedOutroForKey = if (prompt.kind == SkipPromptKind.OUTRO) target.compositeKey else it.dismissedOutroForKey,
            )
        }
        if (prompt.kind == SkipPromptKind.OUTRO && uiState.value.queue?.hasNext == true) {
            confirmAdvanceQueue()
        } else {
            seekTo(prompt.targetPositionMs)
            session.postNotice(if (prompt.kind == SkipPromptKind.INTRO) "已跳过片头" else "已跳过片尾")
        }
    }

    fun dismissSkipPrompt() {
        val target = activeTarget.value ?: return
        val prompt = localState.value.activeSkipPrompt ?: return
        localState.update {
            it.copy(
                activeSkipPrompt = null,
                dismissedIntroForKey = if (prompt.kind == SkipPromptKind.INTRO) target.compositeKey else it.dismissedIntroForKey,
                dismissedOutroForKey = if (prompt.kind == SkipPromptKind.OUTRO) target.compositeKey else it.dismissedOutroForKey,
            )
        }
    }

    fun evaluateSkipRuleTick(): ActiveSkipPrompt? {
        val target = activeTarget.value ?: return null
        val engine = playback.state.value
        if (!engine.isInitialized || engine.siteId != target.siteId || engine.mediaId != target.mediaId) {
            if (localState.value.activeSkipPrompt != null) {
                localState.update { it.copy(activeSkipPrompt = null) }
            }
            return null
        }
        val local = localState.value
        val rule = local.activeSkipRule
        if (rule == null) {
            if (local.activeSkipPrompt != null) {
                localState.update { it.copy(activeSkipPrompt = null) }
            }
            return null
        }
        val positionMs = progressPolicy.currentPlaybackPositionMs()
        val durationMs = progressPolicy.currentEffectiveDurationMs()
        val prompt = PlayerSkipRuleEngine.evaluatePrompt(
            rule = rule,
            positionMs = positionMs,
            durationMs = durationMs,
            introDismissed = local.dismissedIntroForKey == target.compositeKey,
            outroDismissed = local.dismissedOutroForKey == target.compositeKey,
        )
        if (prompt != null &&
            prompt.autoSkip &&
            prompt.kind == SkipPromptKind.INTRO &&
            engine.isPlaying &&
            local.autoSkippedIntroForKey != target.compositeKey
        ) {
            localState.update {
                it.copy(
                    autoSkippedIntroForKey = target.compositeKey,
                    dismissedIntroForKey = target.compositeKey,
                    activeSkipPrompt = null,
                )
            }
            playback.seekTo(prompt.targetPositionMs)
            session.postNotice("已自动跳过片头")
            return null
        }
        if (local.activeSkipPrompt != prompt) {
            localState.update { it.copy(activeSkipPrompt = prompt) }
        }
        return prompt
    }

    // ---- Internal Orchestration ----

    private fun observeAppSettingsSync() {
        viewModelScope.launch {
            preferencesRepository.settings.collect { settings ->
                latestAppSettings.value = settings
                playback.setVolumeBoostPercent(settings.volumeBoostPercent)
            }
        }
    }

    private fun observeSkipRuleSync() {
        val repo = seriesSkipRuleRepository ?: return
        viewModelScope.launch {
            combine(
                activeTarget,
                localState.map { it.detail }.distinctUntilChanged(),
            ) { target, detail ->
                if (target == null) {
                    null
                } else {
                    val key = PlayerSkipRuleEngine.resolveSeriesKey(target.mediaId, target.title, detail)
                    target.siteId to key
                }
            }.distinctUntilChanged().flatMapLatest { pair ->
                if (pair == null) {
                    flowOf<Pair<String, SeriesSkipRule?>>("" to null)
                } else {
                    repo.observeRule(pair.first, pair.second).map { rule -> pair.second to rule }
                }
            }.collect { (seriesKey, rule) ->
                localState.update {
                    it.copy(
                        activeSkipSeriesKey = seriesKey,
                        activeSkipRule = rule,
                    )
                }
            }
        }
    }

    private fun observeEffectiveSpeedSync() {
        viewModelScope.launch {
            val prefsFlow = activeTarget.flatMapLatest { target ->
                if (target == null) {
                    flowOf<Pair<SiteId?, PlaybackPreferences>>(null to PlaybackPreferences())
                } else {
                    preferencesRepository.observeEffectivePlaybackPreferences(target.siteId)
                        .map { prefs -> target.siteId to prefs }
                }
            }
            val controlFlow = localState.map {
                Triple(it.sessionUserSpeed, it.isTemporarySpeedActive, it.temporarySpeedValue)
            }.distinctUntilChanged()

            combine(prefsFlow, controlFlow) { (siteId, prefs), (sessionSpeed, isTemp, tempSpeed) ->
                if (siteId == null || siteId == activeTarget.value?.siteId) {
                    effectivePlaybackPrefs.value = prefs
                }
                val raw = when {
                    isTemp -> tempSpeed
                    sessionSpeed != null -> sessionSpeed
                    else -> prefs.defaultSpeed
                }
                raw.coerceIn(PlayerSessionController.MIN_SPEED, PlayerSessionController.MAX_SPEED)
            }.distinctUntilChanged().collect { desiredSpeed ->
                if (abs(playback.state.value.playbackSpeed - desiredSpeed) > 0.001f) {
                    playback.setPlaybackSpeed(desiredSpeed)
                }
            }
        }
    }

    private fun updateSitePlaybackPreferences(transform: (PlaybackPreferences) -> PlaybackPreferences) {
        val siteId = activeTarget.value?.siteId ?: return
        val current = effectivePlaybackPrefs.value.copy(siteId = siteId)
        val updated = transform(current).copy(siteId = siteId)
        effectivePlaybackPrefs.value = updated
        viewModelScope.launch {
            preferencesRepository.savePlaybackPreferences(updated)
        }
    }

    override fun onCleared() {
        sleepTimer.disarm()
        castController.release()
        val target = activeTarget.value
        if (target != null) {
            progressPolicy.persistFinal(target)
        }
        loadJob?.cancel()
        subtitleJob?.cancel()
        mediaLoader.dispose()
        playback.release()
        super.onCleared()
    }

    companion object {
        const val LOOP_TICK_MS: Long = 150L
        const val IDLE_FOREGROUND_TICK_MS: Long = 500L
        const val STALL_AND_SLEEP_TICK_MS: Long = 500L
        const val PROGRESS_SAVE_INTERVAL_MS: Long = 5_000L
        const val AUTO_CONTINUE_COUNTDOWN_MS: Long = 5_000L
        const val PROGRESS_SAVE_DELTA_MS: Long = 2_000L
        /**
         * Upper bound for a single background sleep-timer wait. Chunking the wait keeps the
         * deadline re-checked against the injectable clock so a cancelled/replaced timer can never
         * leave a stray pause behind; the exclusive end condition still fires exactly on deadline.
         */
        const val BACKGROUND_SLEEP_TIMER_POLL_MS: Long = 15_000L
        const val MIN_SLEEP_MINUTES: Int = 1
        const val MAX_SLEEP_MINUTES: Int = 180
        val SLEEP_TIMER_PRESETS_MINUTES: List<Int> = listOf(5, 15, 30, 60)
        val SPEED_PRESETS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)
    }
}
