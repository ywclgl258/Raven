@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.session.MediaSession
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow

/**
 * Coordinates main-thread audio playback independently of video, including notification and
 * Bluetooth controls through [AudioPlaybackService]. [stopForVideo] keeps the work resumable.
 */
class AudioPlaybackController(
    context: Context,
    private val transportFactory: MediaTransportDataSourceFactory,
    private val settingsDataStore: SettingsDataStore,
    history: HistoryRepository,
    dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val onStartingPlayback: () -> Unit = {},
    artworkBitmapLoader: BitmapLoader? = null,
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
    private var currentWork: AudioWorkPlayback? = null
    private val timer: AudioSleepTimer = AudioSleepTimer(scope, ::pause, ::fadeOutAudio, ::restoreAudioVolume)
    private val engine: AudioPlayerEngine = AudioPlayerEngine(
        appContext, scope, timer, { currentWork }, { updateSessionPresentation() }, ::recordProgress,
    )
    private val tuning: AudioPlaybackTuning = AudioPlaybackTuning(scope, settingsDataStore) { engine.player }
    private val session: AudioMediaSession = AudioMediaSession(
        appContext, scope, settingsDataStore, privateLibrary, artworkBitmapLoader,
    )

    init {
        engine.onAudioSessionIdChanged = tuning::onAudioSessionChanged
    }

    val state: StateFlow<AudioPlaybackState?> = engine.state
    val repeatMode: StateFlow<AudioRepeatMode> = engine.repeatMode
    val shuffleMode: StateFlow<Boolean> = engine.shuffleMode
    val sleepTimer: StateFlow<AudioSleepTimerState> = timer.state

    /** Syncs Boss Key / decoy mode with the lockscreen and notification. */
    fun setSafeCoverMode(enabled: Boolean) {
        if (session.setSafeCoverMode(enabled)) updateSessionPresentation()
    }
    fun currentSession(): MediaSession? = session.currentSession
    fun hasSession(): Boolean = state.value != null

    /** Starts or switches works by queuing all tracks together. Call on the main thread. */
    fun play(request: AudioWorkPlayback) {
        if (request.streams.isEmpty() || !allowsPlayback(request)) return
        onStartingPlayback()
        val exo = engine.player ?: engine.createPlayer().also {
            session.attach(it, { currentWork }, ::allowsPlayback, ::stop, { updateSessionPresentation() }, tuning.seekStepMs)
        }
        if (currentWork != null) engine.sync(forceSave = true)
        currentWork = request
        engine.onWorkChanged(request)

        val mediaSources = request.streams.mapIndexed { index, stream ->
            buildAudioMediaSource(appContext, transportFactory, request, index, stream)
        }
        val startIndex = request.startTrackIndex.coerceIn(0, request.streams.lastIndex)
        exo.setMediaSources(mediaSources, startIndex, request.startPositionMs.coerceAtLeast(0L))
        exo.shuffleModeEnabled = shuffleMode.value
        tuning.applyTo(exo)
        exo.repeatMode = repeatMode.value.toExoRepeatMode()
        exo.setWakeMode(C.WAKE_MODE_NETWORK)
        exo.playWhenReady = true
        exo.prepare()
        updateSessionPresentation(startIndex)
        engine.sync()
        session.startService()
    }

    fun resume() {
        val exo = engine.player ?: return
        val work = currentWork ?: return
        if (!allowsPlayback(work)) return
        onStartingPlayback()
        engine.resetError()
        if (prepareForPlay(exo, restartAtFirstTrack = true)) updateSessionPresentation(0)
        exo.setWakeMode(C.WAKE_MODE_NETWORK)
        exo.play()
        engine.sync()
        session.startService()
    }

    fun pause() {
        engine.player?.pause()
        engine.player?.setWakeMode(C.WAKE_MODE_NONE)
        engine.sync()
    }

    fun togglePlayPause() {
        val exo = engine.player ?: return
        if (shouldPauseOnToggle(exo)) pause() else resume()
    }

    fun seekTo(positionMs: Long) {
        val exo = engine.player ?: return
        val duration = exo.duration.takeIf { it > 0L }
        exo.seekTo(clampSeekPositionMs(positionMs, duration))
        engine.sync()
    }

    fun seekBy(deltaMs: Long) {
        val exo = engine.player ?: return
        seekTo(exo.currentPosition + deltaMs)
    }

    fun seekToTrack(index: Int) {
        val exo = engine.player ?: return
        if (exo.mediaItemCount <= 0) return
        val target = index.coerceIn(0, exo.mediaItemCount - 1)
        engine.resetError()
        exo.seekTo(target, 0L)
        if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
        if (exo.playWhenReady) {
            onStartingPlayback()
            exo.setWakeMode(C.WAKE_MODE_NETWORK)
            session.startService()
        }
        updateSessionPresentation(target)
        engine.sync()
    }

    fun setSpeed(speed: Float) {
        tuning.setSpeed(speed)
        engine.sync()
    }

    fun setSeekStepSeconds(seconds: Int) {
        tuning.setSeekStepSeconds(seconds)
        session.updateSeekStep(tuning.seekStepMs)
    }

    val seekStepMs: Long get() = tuning.seekStepMs

    fun setRepeatMode(mode: AudioRepeatMode) = engine.setRepeatMode(mode)

    fun cycleRepeatMode(): AudioRepeatMode = repeatMode.value.next().also(::setRepeatMode)

    fun setShuffleMode(enabled: Boolean) = engine.setShuffleMode(enabled)

    fun toggleShuffleMode(): Boolean = !shuffleMode.value.also(::setShuffleMode)

    fun seekToNextTrack() {
        engine.player?.takeIf { it.mediaItemCount > 1 }?.seekToNextMediaItem()
    }

    fun seekToPreviousTrack() {
        engine.player?.takeIf { it.mediaItemCount > 1 }?.seekToPreviousMediaItem()
    }

    fun setAudioEqualizerEnabled(enabled: Boolean) = tuning.setEqualizerEnabled(enabled)

    fun setAudioEqualizerBands(bands: List<Int>) = tuning.setEqualizerBands(bands)

    fun setSleepTimerMinutes(minutes: Int): Boolean = timer.start(minutes)

    fun setSleepAfterCurrentTrack() = timer.stopAfterCurrentTrack()

    fun cancelSleepTimer() = timer.cancel()

    fun clearError() = engine.clearError()

    /** Retries the current track with new streams, preserving the playback position. */
    fun retryWithStreams(streams: List<VideoStream>, trackLabels: List<String> = emptyList()) {
        val work = currentWork ?: return
        if (streams.isEmpty()) return
        val positionMs = engine.player?.currentPosition ?: state.value?.positionMs ?: 0L
        play(
            work.copy(
                streams = streams,
                trackLabels = trackLabels.ifEmpty { work.trackLabels },
                startTrackIndex = engine.player?.currentMediaItemIndex ?: work.startTrackIndex,
                startPositionMs = positionMs,
            ),
        )
    }

    fun stop() {
        engine.sync(forceSave = true)
        timer.cancel()
        currentWork = null
        engine.stop()
        session.release()
        engine.release()
        tuning.release()
        session.stopService()
    }

    fun stopForVideo() {
        val exo = engine.player ?: return
        if (exo.isPlaying || exo.playWhenReady) {
            exo.pause()
            engine.sync()
        }
    }

    private fun allowsPlayback(work: AudioWorkPlayback): Boolean = privateLibrary == null ||
        privateLibrary.snapshot()?.allowsMedia(work.siteId, work.mediaId) == true

    private fun updateSessionPresentation(explicitIndex: Int? = null) {
        val work = currentWork ?: return
        session.present(work, explicitIndex ?: engine.player?.currentMediaItemIndex ?: 0)
    }

    private fun recordProgress(snapshot: AudioPlaybackState, force: Boolean) {
        if (settingsDataStore.isIncognitoForSite(snapshot.siteId)) return
        if (privateLibrary != null && privateLibrary.snapshot()?.allowsMedia(snapshot.siteId, snapshot.mediaId) != true) return
        progressRecorder.record(snapshot, force)
    }

    private suspend fun fadeOutAudio(fadeMs: Long): Unit = tuning.fadeOut(fadeMs)

    private fun restoreAudioVolume(): Unit = tuning.restoreVolume()

    companion object {
        const val MIN_SPEED: Float = 0.5f
        const val MAX_SPEED: Float = 3.0f
        const val MIN_SLEEP_MINUTES: Int = 1
        const val MAX_SLEEP_MINUTES: Int = 180
        const val DEFAULT_SEEK_STEP_MS: Long = 15_000L
        /** Privacy-safe request to open the active work after app-lock and library checks. */
        const val EXTRA_OPEN_ACTIVE_AUDIO_WORK: String = "com.raven.app.extra.OPEN_ACTIVE_AUDIO_WORK"
        internal const val AUDIO_SESSION_ACTIVITY_REQUEST_CODE: Int = 1001
    }
}
