package com.raven.app.core.media.playback

import com.raven.app.core.common.RustParsers

enum class StallReason {
    STARTUP_STALL,
    MID_PLAY_STALL,
    REPEATED_STALLS,
}

sealed interface StallDecision {
    data object Hold : StallDecision
    data class Downgrade(val reason: StallReason) : StallDecision
}

/**
 * Pure stall downgrade thresholds.
 *
 * Prompts for downgrade confirmation on any of:
 * - Startup stall `>= 6s` (while `positionMs < 5s`)
 * - Mid-playback single stall `>= 8s`
 * - `>= 3` stalls within a rolling `30s` window
 *
 * Stateful limits enforced by [StallTracker]: at most 2 confirmed downgrades per video and 20s cooldown.
 */
object StallPolicy {
    const val STARTUP_MS: Long = 6_000L
    const val PLAYBACK_MS: Long = 8_000L
    const val WINDOW_MS: Long = 30_000L
    const val MAX_STALLS: Int = 3
    const val STARTUP_POSITION_MS: Long = 5_000L
    const val MAX_DOWNGRADES_PER_VIDEO: Int = 2
    const val COOLDOWN_MS: Long = 20_000L

    fun evaluateReason(bufferingMs: Long, positionMs: Long, stallsInWindow: Int): StallReason? = when {
        positionMs < STARTUP_POSITION_MS && bufferingMs >= STARTUP_MS -> StallReason.STARTUP_STALL
        bufferingMs >= PLAYBACK_MS -> StallReason.MID_PLAY_STALL
        stallsInWindow >= MAX_STALLS -> StallReason.REPEATED_STALLS
        else -> null
    }

    fun shouldDowngrade(bufferingMs: Long, positionMs: Long, stallsInWindow: Int): Boolean =
        evaluateReason(bufferingMs, positionMs, stallsInWindow) != null
}

/**
 * Per-video stateful stall detector enforcing max 2 confirmed downgrades per video and 20s cooldown.
 */
class StallTracker(
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private var state = StallState()
    val downgradeCount: Int get() = state.downgrades

    fun reset() {
        state = StallState()
    }

    private fun apply(signal: StallSignal, now: Long, position: Long = 0L, buffering: Boolean = false): StallDecision {
        val result = state.nativeUpdate(signal, now, position, buffering) ?: state.localUpdate(signal, now, position, buffering)
        state = result.state
        return result.decision
    }

    fun onBufferingChanged(isBuffering: Boolean, nowMs: Long = clockMs()) {
        apply(StallSignal.BUFFER, nowMs, buffering = isBuffering)
    }

    fun stallsInWindow(nowMs: Long = clockMs()): Int {
        apply(StallSignal.PRUNE, nowMs)
        return state.events.size
    }

    fun evaluate(
        positionMs: Long,
        isBuffering: Boolean,
        nowMs: Long = clockMs(),
    ): StallDecision = apply(StallSignal.EVALUATE, nowMs, positionMs, isBuffering)

    /** A prompt starts the cooldown without consuming a downgrade slot. */
    fun recordPrompt(nowMs: Long = clockMs()) {
        apply(StallSignal.PROMPT, nowMs)
    }

    fun recordDowngrade(nowMs: Long = clockMs()) {
        apply(StallSignal.DOWNGRADE, nowMs)
    }
}

internal enum class StallSignal(val code: Int) {
    BUFFER(0), PRUNE(1), EVALUATE(2), PROMPT(3), DOWNGRADE(4),
}

internal data class StallUpdate(val state: StallState, val decision: StallDecision = StallDecision.Hold)

internal data class StallState(
    val downgrades: Int = 0,
    val lastPrompt: Long = Long.MIN_VALUE,
    val started: Long? = null,
    val events: List<Long> = emptyList(),
) {
    fun nativeUpdate(signal: StallSignal, now: Long, position: Long, buffering: Boolean): StallUpdate? =
        RustParsers.request(716, {
            int(signal.code)
            long(now)
            long(position)
            flag(buffering)
            long(StallPolicy.STARTUP_MS)
            long(StallPolicy.PLAYBACK_MS)
            long(StallPolicy.WINDOW_MS)
            int(StallPolicy.MAX_STALLS)
            long(StallPolicy.STARTUP_POSITION_MS)
            int(StallPolicy.MAX_DOWNGRADES_PER_VIDEO)
            long(StallPolicy.COOLDOWN_MS)
            int(downgrades)
            long(lastPrompt)
            flag(started != null)
            started?.let(::long)
            int(events.size)
            events.forEach(::long)
        }) {
            val reason = text().takeIf { it.isNotEmpty() }?.let(StallReason::valueOf)
            val next = StallState(
                downgrades = int().also { require(it >= 0) },
                lastPrompt = long(),
                started = if (flag()) long() else null,
                events = List(count(8).also { require(it <= events.size + 1) }) { long() },
            )
            StallUpdate(next, reason?.let { StallDecision.Downgrade(it) } ?: StallDecision.Hold)
        }

    fun localUpdate(signal: StallSignal, now: Long, position: Long, buffering: Boolean): StallUpdate {
        if (signal == StallSignal.PROMPT || signal == StallSignal.DOWNGRADE) {
            val count = if (signal == StallSignal.DOWNGRADE && downgrades < Int.MAX_VALUE) downgrades + 1 else downgrades
            return StallUpdate(StallState(count, now))
        }
        if (signal == StallSignal.EVALUATE && (downgrades >= StallPolicy.MAX_DOWNGRADES_PER_VIDEO ||
            lastPrompt != Long.MIN_VALUE && now - lastPrompt < StallPolicy.COOLDOWN_MS)
        ) return StallUpdate(this)
        val begin = when {
            signal == StallSignal.PRUNE -> started
            !buffering -> null
            else -> started ?: now
        }
        val add = begin != null && started == null
        val recent = if (signal == StallSignal.BUFFER && !add) events else events.dropWhile { it < now - StallPolicy.WINDOW_MS }
        val next = copy(started = begin, events = if (add) recent + now else recent)
        if (signal != StallSignal.EVALUATE) return StallUpdate(next)
        val elapsed = begin?.let { (now - it).coerceAtLeast(0L) } ?: 0L
        val reason = StallPolicy.evaluateReason(elapsed, position, next.events.size)
        return StallUpdate(next, reason?.let { StallDecision.Downgrade(it) } ?: StallDecision.Hold)
    }
}
