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
    private val fadeOut: suspend (steps: List<AudioFadeStep>) -> Unit,
    private val restoreVolume: () -> Unit,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private var job: Job? = null
    private val _state = MutableStateFlow(AudioSleepTimerState())
    val state = _state.asStateFlow()

    fun start(minutes: Int): Boolean {
        val initial = SleepSignal(SleepEvent.START, minutes).resolve() as? SleepPlan.Count ?: return false
        cancelCountdown()
        val deadline = nowMs() + initial.remainingMs
        _state.value = AudioSleepTimerState(initial.remainingMs, minutes)
        job = scope.launch {
            var nextMs = initial.nextMs
            while (isActive) {
                delay(nextMs.toLong())
                when (val plan = SleepSignal(SleepEvent.TICK, now = nowMs(), deadline = deadline).resolve()) {
                    is SleepPlan.Count -> {
                        _state.value = AudioSleepTimerState(plan.remainingMs, minutes)
                        nextMs = plan.nextMs
                        continue
                    }
                    is SleepPlan.Fade -> {
                        _state.value = AudioSleepTimerState(plan.remainingMs, minutes, fadingOut = true)
                        try {
                            fadeOut(plan.steps)
                        } finally {
                            restoreVolume()
                        }
                    }
                    SleepPlan.Pause -> Unit
                    else -> error("Invalid sleep countdown transition")
                }
                if (isActive) {
                    pause()
                    _state.value = AudioSleepTimerState()
                }
                break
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
        if (SleepSignal(SleepEvent.STATE, playbackState, _state.value.stopAfterCurrentTrack).resolve() == SleepPlan.Clear) {
            _state.value = AudioSleepTimerState()
        }
    }

    fun onTrackTransition(reason: Int): Boolean {
        if (SleepSignal(SleepEvent.TRANSITION, reason, _state.value.stopAfterCurrentTrack).resolve() != SleepPlan.Pause) return false
        _state.value = AudioSleepTimerState()
        return true
    }

    private fun cancelCountdown() {
        job?.cancel()
        job = null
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
