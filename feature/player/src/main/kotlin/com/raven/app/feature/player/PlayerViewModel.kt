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
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.VideoStream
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
    private val playback: PlayerPlaybackPort,
    playbackQueueStore: PlaybackQueueStore,
    private val mediaLoader: PlayerMediaLoader,
    private val library: PlayerLibraryCoordinator,
    private val progressPolicy: PlayerProgressPolicy,
    private val preferencesRepository: PreferencesRepository,
    private val session: PlayerSessionState,
    lanCastManager: LanCastManager? = null,
    privateLibrary: PrivateLibraryAccess? = null,
    seriesSkipRuleRepository: SeriesSkipRuleRepository? = null,
) : ViewModel() {
    private val activeTarget = session.activeTarget
    private val localState = session.localState
    private val latestAppSettings = session.latestAppSettings
    private val skipRuleEditor = PlayerSkipRuleEditor(seriesSkipRuleRepository, session)
    private val settings = PlayerPlaybackSettings(session, playback, preferencesRepository)
    private val subtitles = PlayerSubtitles(session, playback, preferencesRepository)

    internal val cast = bindPlayerCast(lanCastManager, viewModelScope, session, playback) { uiState.value }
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
    private val queueController: PlayerQueueController = PlayerQueueController(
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
    private val opening: PlayerMediaOpening = PlayerMediaOpening(
        session, playback, mediaLoader, progressPolicy, queueController, cast, subtitles, privateLibrary,
    )
    private val skipPrompts: PlayerSkipPrompts = PlayerSkipPrompts(
        session, playback, progressPolicy, { uiState.value.queue?.hasNext == true }, ::confirmAdvanceQueue, ::seekTo,
    )
    private val transport = PlayerTransport(session, playback, progressPolicy, queueController, library) {
        skipPrompts.evaluateSkipRuleTick()
    }
    private val lifecycle = PlayerLifecycle(session, playback, progressPolicy, sleepTimer, queueController, skipPrompts)
    private val flows = PlayerStateFlows(viewModelScope, session, playback, playbackQueueStore, library, preferencesRepository)

    internal val activeLaunchArgs = activeTarget.asStateFlow()
    val sideEffects: SharedFlow<PlayerSideEffect> = session.sideEffects.asSharedFlow()
    internal val pendingQueueNavigation = queueController.pendingNavigation
    internal fun deliverQueueNavigation(id: Long, open: (PlayerSideEffect.QueueNavigation) -> Unit) =
        queueController.deliverNavigation(id, open)
    val seekPreviewFrame: StateFlow<Bitmap?> get() = mediaLoader.seekPreviewFrame
    val externalSubtitle get() = playback.externalSubtitle
    val subtitleOffsetMs = subtitles.subtitleOffsetMs
    val uiState = flows.uiState
    val progressState = flows.progressState
    val structuralUiState = flows.structuralUiState

    init {
        session.bindScope(viewModelScope)
        mediaLoader.startEngineObservation(onEnded = queueController::maybeStartCountdown)
        settings.observeAppSettingsSync()
        settings.observeEffectiveSpeedSync()
        subtitles.observeRestoredOffset(viewModelScope)
        skipRuleEditor.observeRules()
        if (initialArgs != null) open(initialArgs)
    }
    fun currentPlayer() = playback.currentPlayer()
    fun pipAspectRatioPair(): Pair<Int, Int>? = playback.pipAspectRatioPair()
    private fun canOpenQueueItem(item: MediaItem): Boolean = opening.canOpenMedia(item.siteId, item.id)

    /** Opens in-place and flushes watch progress before switching media. */
    fun open(args: PlayerLaunchArgs, forceReload: Boolean = false) {
        opening.open(args, forceReload)
    }
    private fun openQueuedVideo(args: PlayerLaunchArgs, selection: PlayerQueueSelection) {
        opening.open(args, forceReload = true, queueSelection = selection)
    }

    fun retryLoad() = opening.retryLoad()
    fun selectRelatedVideo(item: MediaItem) = opening.selectRelatedVideo(item)

    /** Polls while the calling coroutine is active. Bind to `repeatOnLifecycle(STARTED)`. */
    suspend fun runForegroundTicker() = lifecycle.runForegroundTicker()
    fun onBackgrounded(
        isInPipMode: Boolean,
        keepBackgroundAudio: Boolean = latestAppSettings.value.backgroundAudioPlayback,
    ) = lifecycle.onBackgrounded(isInPipMode, keepBackgroundAudio)
    fun onForegroundResumed() = sleepTimer.disarm()

    fun play() = transport.play()
    fun pause() = transport.pause()
    fun togglePlayPause() = transport.togglePlayPause()
    fun seekTo(positionMs: Long) = transport.seekTo(positionMs)
    fun seekBy(deltaMs: Long) = transport.seekBy(deltaMs)
    fun seekByConfiguredStep(forward: Boolean) = transport.seekByConfiguredStep(forward)
    fun setLoopA(positionMs: Long = currentPlaybackPositionMs()) = transport.setLoopA(positionMs)
    fun setLoopB(positionMs: Long = currentPlaybackPositionMs()): Boolean = transport.setLoopB(positionMs)
    fun clearLoop() = transport.clearLoop()
    fun jumpToLoopStart() = transport.jumpToLoopStart()
    fun clearNotice() = transport.clearNotice()
    fun requestSeekPreviewFrame(positionMs: Long) = mediaLoader.requestSeekPreviewFrame(positionMs)
    fun clearSeekPreviewFrame() = mediaLoader.clearSeekPreviewFrame()
    fun setSessionSpeed(speed: Float) = settings.setSessionSpeed(speed)
    fun resetSessionSpeedToDefault() = settings.resetSessionSpeedToDefault()
    fun startTemporarySpeed() = settings.startTemporarySpeed()
    fun updateTemporarySpeed(speed: Float) = settings.updateTemporarySpeed(speed)
    fun lockTemporarySpeed() = settings.lockTemporarySpeed()
    fun unlockTemporarySpeed() = settings.unlockTemporarySpeed()
    fun stopTemporarySpeed() = settings.stopTemporarySpeed()
    fun setVolumeBoostPercent(percent: Int) = settings.setVolumeBoostPercent(percent)
    fun updateSubtitleAppearance(
        sizePercent: Int,
        bottomPercent: Int,
        strokeAlpha: Float = latestAppSettings.value.subtitleStrokeAlpha,
    ) = settings.updateSubtitleAppearance(sizePercent, bottomPercent, strokeAlpha)
    fun updateDefaultResizeMode(mode: VideoResizeMode) = settings.updateDefaultResizeMode(mode)
    fun selectStream(stream: VideoStream, saveAsSiteDefault: Boolean = false) = settings.selectStream(stream, saveAsSiteDefault)
    fun updateDefaultSpeedPreference(speed: Float) = settings.updateDefaultSpeedPreference(speed)
    fun updateLongPressSpeedPreference(speed: Float) = settings.updateLongPressSpeedPreference(speed)
    fun updateSeekStepSecondsPreference(seconds: Int) = settings.updateSeekStepSecondsPreference(seconds)
    fun updateGestureSensitivitySecondsPreference(seconds: Int) = settings.updateGestureSensitivitySecondsPreference(seconds)
    fun updateAutoFullscreenPreference(enabled: Boolean) = settings.updateAutoFullscreenPreference(enabled)
    fun updateAutoDownloadPreference(enabled: Boolean) = settings.updateAutoDownloadPreference(enabled)
    fun resetSitePlaybackPreferences() = settings.resetSitePlaybackPreferences()
    fun selectAudioTrack(groupIndex: Int, trackIndex: Int) = subtitles.selectAudioTrack(groupIndex, trackIndex)
    fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int) = subtitles.selectSubtitleTrack(groupIndex, trackIndex)
    fun disableSubtitles() = subtitles.disableSubtitles()
    fun selectExternalSubtitle() = playback.selectExternalSubtitle()
    fun setSubtitleOffsetSeconds(seconds: Float) = subtitles.setSubtitleOffsetSeconds(seconds)
    fun adjustSubtitleOffsetMs(deltaMs: Int) = subtitles.adjustSubtitleOffsetMs(deltaMs)
    fun loadPickedSubtitle(targetKey: String, uri: Uri) = subtitles.loadPickedSubtitle(targetKey, uri)
    fun removeExternalSubtitle() = subtitles.removeExternalSubtitle()
    fun setActiveSheetOpen(open: Boolean) { session.activeSheetOpen.value = open }
    fun setLocked(locked: Boolean) = localState.update { it.copy(isLocked = locked) }
    fun toggleLock() = localState.update { it.copy(isLocked = !it.isLocked) }
    fun setFullscreenState(fullscreen: Boolean) = localState.update { it.copy(isFullscreen = fullscreen) }
    fun setSleepTimerMinutes(minutes: Int): Boolean = sleepTimer.setMinutes(minutes)
    fun cancelSleepTimer() = sleepTimer.cancel()
    fun evaluateSleepTimerTick(nowElapsedMs: Long = session.elapsedRealtimeMs()): Boolean = sleepTimer.evaluateTick(nowElapsedMs)
    /** Synchronous relay teardown for Activity `onDestroy`. */
    fun releaseLanCast() = cast.release()
    fun launchSystemExternalPlayer(): Boolean = cast.launchExternalPlayer()
    fun toggleWatchLater() = library.toggleWatchLater()
    fun setShelfMembership(shelfId: String, add: Boolean) = library.setShelfMembership(shelfId, add)
    fun createShelfAndAdd(name: String) = library.createShelfAndAdd(name)
    fun toggleFavorite() = library.toggleFavorite()
    internal fun hasVideoDownloadSource(siteId: SiteId?): Boolean = mediaLoader.hasVideoDownloadSource(siteId)
    fun enqueueDownload(stream: VideoStream? = null, groupName: String = "") = library.enqueueDownload(stream, groupName)
    fun toggleLike() = library.toggleLike()
    fun toggleTagSubscription(tag: TagRef) = library.toggleTagSubscription(tag)
    fun toggleTagFavorite(tag: TagRef) = library.toggleTagFavorite(tag)
    fun saveCustomTagTranslation(tag: TagRef, chineseName: String) = library.saveCustomTagTranslation(tag, chineseName)
    fun addTimeBookmark(
        label: String,
        groupName: String = "",
        positionMs: Long = currentPlaybackPositionMs(),
        endPositionMs: Long? = null,
    ) = transport.addTimeBookmark(label, groupName, positionMs, endPositionMs)
    fun updateTimeBookmark(bookmark: TimeBookmark, label: String, groupName: String) = library.updateTimeBookmark(bookmark, label, groupName)
    fun deleteTimeBookmark(bookmarkId: String) = library.deleteTimeBookmark(bookmarkId)
    fun jumpToTimeBookmark(bookmark: TimeBookmark) = transport.jumpToTimeBookmark(bookmark)

    fun updateAutoContinuePreference(enabled: Boolean) {
        latestAppSettings.update { it.copy(autoContinueQueue = enabled) }
        if (enabled) queueController.maybeStartCountdown() else queueController.clearCountdown()
        viewModelScope.launch { preferencesRepository.setAutoContinueQueue(enabled) }
    }
    fun selectQueueItem(index: Int): Boolean = queueController.select(index)
    fun removeQueueItem(index: Int): Boolean = queueController.remove(index)
    fun confirmAdvanceQueue(): Boolean = queueController.advance()
    fun cancelAutoContinueCountdown() = queueController.cancelCountdown()
    fun evaluateAutoContinueTick(nowElapsedMs: Long = session.elapsedRealtimeMs()): Boolean = queueController.evaluateTick(nowElapsedMs)
    fun endQueue() = queueController.end()
    fun backgroundProgressCheckpoint(): (Boolean) -> Unit = progressPolicy.backgroundCheckpoint()

    suspend fun flushWatchProgress() { activeTarget.value?.let { progressPolicy.flush(it) } }
    fun currentPlaybackPositionMs(): Long = progressPolicy.currentPlaybackPositionMs()
    fun saveSkipRule(introStartSeconds: Int, introEndSeconds: Int, outroDurationSeconds: Int, autoSkip: Boolean) =
        skipRuleEditor.save(introStartSeconds, introEndSeconds, outroDurationSeconds, autoSkip)
    fun clearSkipRule() = skipRuleEditor.clear()
    fun executeSkipPrompt() = skipPrompts.executeSkipPrompt()
    fun dismissSkipPrompt() = skipPrompts.dismissSkipPrompt()
    fun evaluateSkipRuleTick(): ActiveSkipPrompt? = skipPrompts.evaluateSkipRuleTick()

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
