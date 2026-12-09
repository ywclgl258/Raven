package com.raven.app.core.media.playback

/**
 * Tuning, equalizer, sleep-timer and track-navigation controls for [AudioPlaybackController].
 *
 * Same-package extensions keeping the controller under the detekt function ceiling; they only
 * forward to [AudioPlaybackTuning], [AudioSleepTimer] and the player engine.
 */
fun AudioPlaybackController.setSpeed(speed: Float) {
    tuning.setSpeed(speed)
    engine.sync()
}

fun AudioPlaybackController.setSeekStepSeconds(seconds: Int) {
    tuning.setSeekStepSeconds(seconds)
    session.updateSeekStep(tuning.seekStepMs)
}

fun AudioPlaybackController.setRepeatMode(mode: AudioRepeatMode) = engine.setRepeatMode(mode)

fun AudioPlaybackController.cycleRepeatMode(): AudioRepeatMode =
    repeatMode.value.next().also { setRepeatMode(it) }

fun AudioPlaybackController.setShuffleMode(enabled: Boolean) = engine.setShuffleMode(enabled)

fun AudioPlaybackController.toggleShuffleMode(): Boolean = !shuffleMode.value.also { setShuffleMode(it) }

fun AudioPlaybackController.seekToNextTrack() {
    engine.player?.takeIf { it.mediaItemCount > 1 }?.seekToNextMediaItem()
}

fun AudioPlaybackController.seekToPreviousTrack() {
    engine.player?.takeIf { it.mediaItemCount > 1 }?.seekToPreviousMediaItem()
}

fun AudioPlaybackController.setAudioEqualizerEnabled(enabled: Boolean) = tuning.setEqualizerEnabled(enabled)

fun AudioPlaybackController.setAudioEqualizerBands(bands: List<Int>) = tuning.setEqualizerBands(bands)

fun AudioPlaybackController.setSleepTimerMinutes(minutes: Int): Boolean = timer.start(minutes)

fun AudioPlaybackController.setSleepAfterCurrentTrack() = timer.stopAfterCurrentTrack()

fun AudioPlaybackController.cancelSleepTimer() = timer.cancel()

fun AudioPlaybackController.clearError() = engine.clearError()

