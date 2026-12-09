@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.model.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Owns player tuning that must survive work switches: persisted playback speed, the unified seek
 * step, and the sleep-timer volume fade. Keeps [AudioPlaybackController] wiring-only.
 */
internal class AudioPlaybackTuning(
    private val scope: CoroutineScope,
    private val settings: SettingsDataStore,
    private val player: () -> ExoPlayer?,
) {
    var preferredSpeed: Float = 1.0f
        private set
    var seekStepMs: Long = AudioPlaybackController.DEFAULT_SEEK_STEP_MS
        private set
    private var persistSpeedJob: Job? = null
    private var preFadeVolume = 1f
    private val equalizer = AudioEqualizer(scope, settings)

    init {
        scope.launch {
            val persisted = settings.readPersistedSettings()
            preferredSpeed = persisted.audioPlaybackSpeed.coerceIn(
                AudioPlaybackController.MIN_SPEED,
                AudioPlaybackController.MAX_SPEED,
            )
            seekStepMs = persisted.audioSeekStepSeconds.coerceIn(
                AppSettings.MIN_AUDIO_SEEK_STEP_SECONDS,
                AppSettings.MAX_AUDIO_SEEK_STEP_SECONDS,
            ) * 1_000L
            player()?.let(::applyTo)
        }
    }

    /** Applies the persisted speed and unified seek step to a freshly created player. */
    fun applyTo(exo: ExoPlayer) {
        exo.setPlaybackSpeed(preferredSpeed)
        exo.setSeekBackIncrementMs(seekStepMs)
        exo.setSeekForwardIncrementMs(seekStepMs)
    }

    fun setSpeed(speed: Float) {
        preferredSpeed = speed.coerceIn(
            AudioPlaybackController.MIN_SPEED,
            AudioPlaybackController.MAX_SPEED,
        )
        player()?.setPlaybackSpeed(preferredSpeed)
        persistSpeedJob?.cancel()
        persistSpeedJob = scope.launch {
            delay(SPEED_PERSIST_DEBOUNCE_MS)
            settings.playback.setAudioPlaybackSpeed(preferredSpeed)
        }
    }

    fun setSeekStepSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            AppSettings.MIN_AUDIO_SEEK_STEP_SECONDS,
            AppSettings.MAX_AUDIO_SEEK_STEP_SECONDS,
        )
        val stepMs = clamped * 1_000L
        if (stepMs == seekStepMs) return
        seekStepMs = stepMs
        player()?.let {
            it.setSeekBackIncrementMs(stepMs)
            it.setSeekForwardIncrementMs(stepMs)
        }
        scope.launch { settings.playback.setAudioSeekStepSeconds(clamped) }
    }

    /** Smoothly ramps the player volume to silence over [fadeMs]; call [restoreVolume] afterwards. */
    suspend fun fadeOut(fadeMs: Long) {
        val exo = player() ?: return
        preFadeVolume = exo.volume
        val steps = (fadeMs / FADE_STEP_MS).toInt().coerceIn(1, MAX_FADE_STEPS)
        val stepDelayMs = (fadeMs / steps).coerceAtLeast(1L)
        for (step in 1..steps) {
            exo.volume = (preFadeVolume * (1f - step.toFloat() / steps)).coerceIn(0f, 1f)
            delay(stepDelayMs)
        }
    }

    fun restoreVolume() {
        player()?.volume = preFadeVolume
    }

    fun onAudioSessionChanged(audioSessionId: Int) = equalizer.attachTo(audioSessionId)

    fun setEqualizerEnabled(enabled: Boolean) = equalizer.setEnabled(enabled)

    fun setEqualizerBands(bands: List<Int>) = equalizer.setBands(bands)

    fun release() {
        equalizer.release()
    }

    private companion object {
        const val SPEED_PERSIST_DEBOUNCE_MS = 400L
        const val FADE_STEP_MS = 250L
        const val MAX_FADE_STEPS = 40
    }
}
