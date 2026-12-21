package com.raven.app.core.media.playback

import com.raven.app.core.common.RustParsers

internal data class AudioFadeStep(val gain: Float, val delayMs: Int)

internal sealed interface SleepPlan {
    data object Keep : SleepPlan
    data object Pause : SleepPlan
    data object Clear : SleepPlan
    data class Count(val remainingMs: Long, val nextMs: Int) : SleepPlan
    data class Fade(val remainingMs: Long, val steps: List<AudioFadeStep>) : SleepPlan
}

internal enum class SleepEvent(val code: Int) { START(0), TICK(1), TRANSITION(2), STATE(3) }

internal data class SleepSignal(
    val event: SleepEvent,
    val argument: Int = 0,
    val stopAfterTrack: Boolean = false,
    val now: Long = 0L,
    val deadline: Long = 0L,
) {
    fun resolve(): SleepPlan = native() ?: local()

    fun native(): SleepPlan? = RustParsers.request(718, {
        int(event.code)
        int(argument)
        flag(stopAfterTrack)
        long(now)
        long(deadline)
        int(AudioPlaybackController.MIN_SLEEP_MINUTES)
        int(AudioPlaybackController.MAX_SLEEP_MINUTES)
    }) {
        when (int()) {
            0 -> SleepPlan.Keep
            1 -> SleepPlan.Pause
            2 -> SleepPlan.Clear
            3 -> SleepPlan.Count(
                long().also { require(it > 0) },
                int().also { require(it in 1..1_000) },
            )
            4 -> {
                val remaining = long()
                val steps = List(count(8).also { require(it in 1..40) }) {
                    AudioFadeStep(
                        Float.fromBits(int()).also { require(it in 0f..1f) },
                        int().also { require(it in 1..10_000) },
                    )
                }
                require(steps.last().gain == 0f && steps.sumOf { it.delayMs.toLong() } == remaining)
                SleepPlan.Fade(remaining, steps)
            }
            else -> throw IllegalArgumentException("Unknown sleep command")
        }.also { command ->
            require(when (event) {
                SleepEvent.START -> command == SleepPlan.Keep || command is SleepPlan.Count
                SleepEvent.TICK -> command == SleepPlan.Pause || command is SleepPlan.Count || command is SleepPlan.Fade
                SleepEvent.TRANSITION -> command == SleepPlan.Keep || command == SleepPlan.Pause
                SleepEvent.STATE -> command == SleepPlan.Keep || command == SleepPlan.Clear
            })
        }
    }

    fun local(): SleepPlan {
        val remaining = when (event) {
            SleepEvent.START -> (normalizeAudioSleepMinutes(argument) ?: return SleepPlan.Keep) * 60_000L
            SleepEvent.TICK -> computeAudioSleepRemainingMs(deadline, now)
            SleepEvent.TRANSITION -> return if (shouldPauseOnAudioTrackTransition(argument, stopAfterTrack)) {
                SleepPlan.Pause
            } else SleepPlan.Keep
            SleepEvent.STATE -> return if (shouldClearStopAfterTrackOnPlaybackState(argument, stopAfterTrack)) {
                SleepPlan.Clear
            } else SleepPlan.Keep
        }
        if (remaining <= 0L) return SleepPlan.Pause
        if (remaining > 10_000L) return SleepPlan.Count(remaining, (remaining - 10_000L).coerceAtMost(1_000L).toInt())
        val steps = (remaining / 250L).toInt().coerceAtLeast(1)
        return SleepPlan.Fade(remaining, (1..steps).map { step ->
            val wait = (remaining * step / steps) - (remaining * (step - 1) / steps)
            AudioFadeStep(1f - step.toFloat() / steps, wait.toInt())
        })
    }
}
