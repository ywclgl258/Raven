package com.raven.app.core.media.playback

import android.os.SystemClock
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Main-thread sleep timer owned by the active audio session. */
internal class AudioSleepTimer(
    private val scope: CoroutineScope,
    private val pause: () -> Unit,
    private val fadeOut: suspend (fadeMs: Long) -> Unit = {},
    private val restoreVolume: () -> Unit = {},
) {
    private var job: Job? = null
    private val _state = MutableStateFlow(AudioSleepTimerState())
    val state = _state.asStateFlow()

    fun start(minutes: Int): Boolean {
        val validMinutes = normalizeAudioSleepMinutes(minutes) ?: return false
        job?.cancel()
        val durationMs = validMinutes * 60_000L
        val deadline = SystemClock.elapsedRealtime() + durationMs
        _state.value = AudioSleepTimerState(remainingMs = durationMs, durationMinutes = validMinutes)
        job = scope.launch {
            while (isActive) {
                val remaining = computeAudioSleepRemainingMs(deadline, SystemClock.elapsedRealtime())
                if (remaining <= 0L) {
                    _state.value = AudioSleepTimerState()
                    pause()
                    break
                }
                if (remaining <= FADE_OUT_WINDOW_MS) {
                    _state.value = AudioSleepTimerState(
                        remainingMs = remaining,
                        durationMinutes = validMinutes,
                        fadingOut = true,
                    )
                    // Cancelling mid-fade must still restore the user's volume baseline.
                    try {
                        fadeOut(remaining)
                    } finally {
                        restoreVolume()
                    }
                    if (!isActive) break
                    _state.value = AudioSleepTimerState()
                    pause()
                    break
                }
                _state.value = AudioSleepTimerState(remainingMs = remaining, durationMinutes = validMinutes)
                delay(remaining.coerceAtMost(SLEEP_TIMER_POLL_MS))
            }
        }
        return true
    }

    fun stopAfterCurrentTrack() {
        cancelCountdown()
        _state.value = AudioSleepTimerState(stopAfterCurrentTrack = true)
    }

    fun cancel() {
        cancelCountdown()
        if (_state.value.isActive) _state.value = AudioSleepTimerState()
    }

    fun onPlaybackStateChanged(playbackState: Int) {
        if (shouldClearStopAfterTrackOnPlaybackState(playbackState, _state.value.stopAfterCurrentTrack)) {
            _state.value = AudioSleepTimerState()
        }
    }

    fun onTrackTransition(reason: Int): Boolean {
        if (!shouldPauseOnAudioTrackTransition(reason, _state.value.stopAfterCurrentTrack)) return false
        _state.value = AudioSleepTimerState()
        return true
    }

    private fun cancelCountdown() {
        job?.cancel()
        job = null
    }

    private companion object {
        const val SLEEP_TIMER_POLL_MS = 1_000L
        const val FADE_OUT_WINDOW_MS = 10_000L
    }
}

internal fun normalizeAudioSleepMinutes(minutes: Int): Int? =
    minutes.takeIf { it in AudioPlaybackController.MIN_SLEEP_MINUTES..AudioPlaybackController.MAX_SLEEP_MINUTES }

internal fun computeAudioSleepRemainingMs(deadlineElapsedMs: Long, nowElapsedMs: Long): Long =
    (deadlineElapsedMs - nowElapsedMs).coerceAtLeast(0L)

internal fun shouldPauseOnAudioTrackTransition(
    reason: Int,
    stopAfterCurrentTrack: Boolean,
): Boolean = stopAfterCurrentTrack && (
    reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
    )

internal fun shouldClearStopAfterTrackOnPlaybackState(
    playbackState: Int,
    stopAfterCurrentTrack: Boolean,
): Boolean = stopAfterCurrentTrack && playbackState == Player.STATE_ENDED
