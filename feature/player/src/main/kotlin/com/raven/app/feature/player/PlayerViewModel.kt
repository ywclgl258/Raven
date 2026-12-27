package com.raven.app.feature.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SeriesSkipRuleRepository
import com.raven.app.core.media.cast.LanCastDevice
import com.raven.app.core.media.cast.LanCastManager
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Screen entry point for an in-place video playback session. */
class PlayerViewModel internal constructor(
    initialArgs: PlayerLaunchArgs? = null,
    internal val playback: PlayerPlaybackPort,
    playbackQueueStore: PlaybackQueueStore,
    internal val mediaLoader: PlayerMediaLoader,
    internal val library: PlayerLibraryCoordinator,
    internal val progressPolicy: PlayerProgressPolicy,
    internal val preferencesRepository: PreferencesRepository,
    internal val session: PlayerSessionState,
    lanCastManager: LanCastManager? = null,
    privateLibrary: PrivateLibraryAccess? = null,
    seriesSkipRuleRepository: SeriesSkipRuleRepository? = null,
) : ViewModel() {
    internal val activeTarget = session.activeTarget
    internal val localState = session.localState
    internal val latestAppSettings = session.latestAppSettings
    internal val skipRuleEditor = PlayerSkipRuleEditor(seriesSkipRuleRepository, session)
    internal val settings = PlayerPlaybackSettings(session, playback, preferencesRepository)
    internal val subtitles = PlayerSubtitles(session, playback, preferencesRepository)

    internal val cast = bindPlayerCast(lanCastManager, viewModelScope, session, playback) { uiState.value }
    internal val sleepTimer = PlayerSleepTimer(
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
    internal val queueController: PlayerQueueController = PlayerQueueController(
        store = playbackQueueStore,
        scope = viewModelScope,
        activeTarget = { activeTarget.value },
        localState = localState,
        settings = { latestAppSettings.value },
        engine = { playback.state.value },
        elapsedRealtime = session.elapsedRealtimeMs,
        openArgs = ::openQueuedVideo,
        canOpenItem = { item -> canOpenQueueItem(item) },
        persistProgress = progressPolicy::persist,
        notice = session::postNotice,
    )
    internal val playbackExtras = PlayerPlaybackExtras(session, playback, queueController)
    internal val opening: PlayerMediaOpening = PlayerMediaOpening(
        session, playback, mediaLoader, progressPolicy, queueController, cast, subtitles, privateLibrary,
    )
    internal val skipPrompts: PlayerSkipPrompts = PlayerSkipPrompts(
        session, playback, progressPolicy, { uiState.value.queue?.hasNext == true }, ::confirmAdvanceQueue, ::seekTo,
    )
    internal val transport = PlayerTransport(session, playback, progressPolicy, queueController, library) {
        skipPrompts.evaluateSkipRuleTick()
    }
    internal val lifecycle = PlayerLifecycle(session, playback, progressPolicy, sleepTimer, queueController, skipPrompts)
    private val flows = PlayerStateFlows(viewModelScope, session, playback, playbackQueueStore, library, preferencesRepository)

    internal val activeLaunchArgs = activeTarget.asStateFlow()
    val sideEffects: SharedFlow<PlayerSideEffect> = session.sideEffects.asSharedFlow()
    internal val pendingQueueNavigation = queueController.pendingNavigation
    val seekPreviewFrame: StateFlow<Bitmap?> get() = mediaLoader.seekPreviewFrame
    val externalSubtitle get() = playback.externalSubtitle
    val subtitleOffsetMs = subtitles.subtitleOffsetMs
    val uiState = flows.uiState
    val progressState = flows.progressState
    val structuralUiState = flows.structuralUiState
    val sleepTimerState: StateFlow<PlayerSleepTimerState> = flows.sleepTimerState

    init {
        session.bindScope(viewModelScope)
        mediaLoader.startEngineObservation(onEnded = queueController::maybeStartCountdown)
        settings.observeAppSettingsSync()
        settings.observeEffectiveSpeedSync()
        subtitles.observeRestoredOffset(viewModelScope)
        skipRuleEditor.observeRules()
        if (initialArgs != null) open(initialArgs)
    }
    private fun canOpenQueueItem(item: MediaItem): Boolean = opening.canOpenMedia(item.siteId, item.id)

    /** Opens in-place and flushes watch progress before switching media. */
    fun open(args: PlayerLaunchArgs, forceReload: Boolean = false) {
        opening.open(args, forceReload)
    }
    private fun openQueuedVideo(args: PlayerLaunchArgs, selection: PlayerQueueSelection) {
        opening.open(args, forceReload = true, queueSelection = selection)
    }

    fun onBackgrounded(
        isInPipMode: Boolean,
        keepBackgroundAudio: Boolean = latestAppSettings.value.backgroundAudioPlayback,
    ) = lifecycle.onBackgrounded(isInPipMode, keepBackgroundAudio)
    fun pause() = transport.pause()
    fun togglePlayPause() = transport.togglePlayPause()
    fun seekBy(deltaMs: Long) = transport.seekBy(deltaMs)

    private var removalJob: Job? = null

    internal fun deleteDownload(item: DownloadItem) {
        if (removalJob?.isActive == true) {
            showMessage("正在删除离线下载，请稍后再试")
            return
        }
        val target = activeTarget.value ?: return
        if (item !in uiState.value.completedDownloads || target.siteId != item.siteId || target.mediaId != item.mediaId) return
        removalJob = viewModelScope.launch {
            val engine = playback.state.value
            val restore = if (engine.isOffline && engine.offlineDownloadId == item.id) {
                target.copy(
                    startPositionMs = progressPolicy.currentPlaybackPositionMs(),
                    autoplay = engine.isPlaying || engine.playWhenReady,
                )
            } else null
            val result = suspendRunCatching {
                if (restore != null) {
                    progressPolicy.persistAsync(target)
                    playback.release()
                }
                library.offline.deleteCompleted(item)
            }
            // A queue change or manual retry may have started a new session while Media3 removed the file.
            val releasedTarget = restore?.takeIf { activeTarget.value == target && !playback.state.value.isInitialized }
            if (result.getOrNull() != true) {
                if (releasedTarget != null) opening.open(releasedTarget, forceReload = true)
                val message = if (result.isFailure) result.exceptionOrNull()?.message ?: "删除离线下载失败"
                else "下载状态已变化，请重新确认"
                showMessage(message)
            } else if (releasedTarget != null) {
                session.sideEffects.emit(PlayerSideEffect.CloseAfterRemoval)
            } else {
                showMessage("已删除离线下载")
            }
        }
    }

    fun showMessage(message: String) {
        session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage(message))
    }
    /** Synchronous relay teardown for Activity `onDestroy`. */
    fun releaseLanCast() = cast.release()
    fun backgroundProgressCheckpoint(): (Boolean) -> Unit = progressPolicy.backgroundCheckpoint()

    override fun onCleared() {
        sleepTimer.disarm()
        cast.release()
        activeTarget.value?.let(progressPolicy::persistAsync)
        opening.cancel()
        subtitles.cancel()
        mediaLoader.dispose()
        playback.release()
    }

    companion object {
        const val LOOP_TICK_MS: Long = 150L
        const val IDLE_FOREGROUND_TICK_MS: Long = 500L
        const val STALL_AND_SLEEP_TICK_MS: Long = 500L
        const val PROGRESS_SAVE_INTERVAL_MS: Long = 5_000L
        const val AUTO_CONTINUE_COUNTDOWN_MS: Long = 5_000L
        const val PROGRESS_SAVE_DELTA_MS: Long = 2_000L
        const val BACKGROUND_SLEEP_TIMER_POLL_MS: Long = 15_000L
        const val MIN_SLEEP_MINUTES: Int = 1
        const val MAX_SLEEP_MINUTES: Int = 180
        val SLEEP_TIMER_PRESETS_MINUTES: List<Int> = listOf(5, 15, 30, 60)
        val SPEED_PRESETS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)
    }
}
