package com.raven.app.core.media.playback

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
    private val stallEvents = ArrayDeque<Long>()
    private var bufferingStartedAtMs: Long? = null
    private var lastDowngradeAtMs: Long = Long.MIN_VALUE

    var downgradeCount: Int = 0
        private set

    fun reset() {
        stallEvents.clear()
        bufferingStartedAtMs = null
        lastDowngradeAtMs = Long.MIN_VALUE
        downgradeCount = 0
    }

    fun onBufferingChanged(isBuffering: Boolean, nowMs: Long = clockMs()) {
        if (isBuffering) {
            if (bufferingStartedAtMs == null) {
                bufferingStartedAtMs = nowMs
                pruneWindow(nowMs)
                stallEvents.addLast(nowMs)
            }
        } else {
            bufferingStartedAtMs = null
        }
    }

    fun stallsInWindow(nowMs: Long = clockMs()): Int {
        pruneWindow(nowMs)
        return stallEvents.size
    }

    fun evaluate(
        positionMs: Long,
        isBuffering: Boolean,
        nowMs: Long = clockMs(),
    ): StallDecision {
        if (downgradeCount >= StallPolicy.MAX_DOWNGRADES_PER_VIDEO) {
            return StallDecision.Hold
        }
        if (lastDowngradeAtMs != Long.MIN_VALUE && (nowMs - lastDowngradeAtMs) < StallPolicy.COOLDOWN_MS) {
            return StallDecision.Hold
        }
        if (isBuffering && bufferingStartedAtMs == null) {
            onBufferingChanged(true, nowMs)
        } else if (!isBuffering) {
            bufferingStartedAtMs = null
        }
        pruneWindow(nowMs)
        val bufferingMs = bufferingStartedAtMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L
        val reason = StallPolicy.evaluateReason(
            bufferingMs = bufferingMs,
            positionMs = positionMs,
            stallsInWindow = stallEvents.size,
        )
        return if (reason != null) StallDecision.Downgrade(reason) else StallDecision.Hold
    }

    /**
     * Records that a downgrade prompt was surfaced, starting the cooldown without consuming a downgrade slot.
     */
    fun recordPrompt(nowMs: Long = clockMs()) {
        lastDowngradeAtMs = nowMs
        stallEvents.clear()
        bufferingStartedAtMs = null
    }

    /**
     * Records that an actual stream downgrade took place, starting the 20s cooldown window.
     */
    fun recordDowngrade(nowMs: Long = clockMs()) {
        downgradeCount += 1
        lastDowngradeAtMs = nowMs
        stallEvents.clear()
        bufferingStartedAtMs = null
    }

    private fun pruneWindow(nowMs: Long) {
        val cutoff = nowMs - StallPolicy.WINDOW_MS
        while (stallEvents.isNotEmpty() && stallEvents.first() < cutoff) {
            stallEvents.removeFirst()
        }
    }
}
