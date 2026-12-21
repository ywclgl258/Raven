package com.raven.app.core.media.playback

import com.raven.app.core.common.RustParsers
import org.junit.Assert.assertEquals
import org.junit.Test

class NativeStallTrackerTest {
    @Test
    fun nativeHistoryMatchesEveryTransitionIncludingPromptWithoutConfirmation() {
        var state = StallState()
        fun send(event: StallSignal, now: Long, buffering: Boolean = false, position: Long = 0): StallDecision {
            val native = state.nativeUpdate(event, now, position, buffering)
            val expected = state.localUpdate(event, now, position, buffering)
            assertEquals(if (RustParsers.available) expected else null, native)
            state = expected.state
            return expected.decision
        }
        send(StallSignal.BUFFER, 0, true)
        send(StallSignal.BUFFER, 50, true)
        assertEquals(StallDecision.Hold, send(StallSignal.EVALUATE, 5_999, true))
        assertEquals(StallDecision.Downgrade(StallReason.STARTUP_STALL), send(StallSignal.EVALUATE, 6_000, true))
        send(StallSignal.PROMPT, 6_001)
        assertEquals(0, state.downgrades)
        assertEquals(StallDecision.Hold, send(StallSignal.EVALUATE, 26_000, true))
        send(StallSignal.BUFFER, 26_001, true)
        assertEquals(StallDecision.Downgrade(StallReason.MID_PLAY_STALL), send(StallSignal.EVALUATE, 34_001, true, 9_000))
        send(StallSignal.DOWNGRADE, 34_002)
        for (time in listOf(54_002L, 60_000L, 84_002L)) {
            send(StallSignal.BUFFER, time, true)
            send(StallSignal.BUFFER, time, false)
        }
        assertEquals(StallDecision.Downgrade(StallReason.REPEATED_STALLS), send(StallSignal.EVALUATE, 84_002))
        send(StallSignal.PRUNE, 84_003)
        assertEquals(2, state.events.size)
        send(StallSignal.DOWNGRADE, 85_000)
        send(StallSignal.BUFFER, 120_000, true)
        assertEquals(StallDecision.Hold, send(StallSignal.EVALUATE, 130_000, true))
    }
}
