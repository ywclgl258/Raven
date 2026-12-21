package com.raven.app.core.media.playback

import androidx.media3.common.Player
import com.raven.app.core.common.RustParsers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NativeAudioSleepTest {
    @Test
    fun nativeEventsIncludeEndOfPlaylistRepeatManualSeekExpiryAndLateClock() {
        fun check(signal: SleepSignal): SleepPlan {
            val local = signal.local()
            assertEquals(if (RustParsers.available) local else null, signal.native())
            return local
        }
        for (duration in listOf(-1, 0, 1, 45, 180, 181)) check(SleepSignal(SleepEvent.START, duration))
        for (enabled in listOf(false, true)) {
            for (reason in listOf(
                Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
                Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED,
            )) check(SleepSignal(SleepEvent.TRANSITION, reason, enabled))
            check(SleepSignal(SleepEvent.STATE, Player.STATE_ENDED, enabled))
            check(SleepSignal(SleepEvent.STATE, Player.STATE_READY, enabled))
        }
        for (remaining in listOf(20_000L, 10_001L, 10_000L, 9_999L, 251L, 1L, 0L, -5L)) {
            val plan = check(SleepSignal(SleepEvent.TICK, now = 50_000L, deadline = remaining + 50_000L))
            if (plan is SleepPlan.Fade) {
                assertEquals(remaining, plan.steps.sumOf { it.delayMs.toLong() })
                assertTrue(plan.steps.zipWithNext().all { (a, b) -> a.gain > b.gain })
            }
        }
    }

    @Test
    fun replacementDuringFadeRestoresVolumeAndCannotPauseNewTimer() = runTest {
        var pauses = 0
        var restorations = 0
        val timer = AudioSleepTimer(
            backgroundScope,
            pause = { pauses++ },
            fadeOut = { steps -> steps.forEach { delay(it.delayMs.toLong()) } },
            restoreVolume = { restorations++ },
            nowMs = { testScheduler.currentTime },
        )
        assertTrue(timer.start(1))
        advanceTimeBy(50_000L)
        runCurrent()
        assertTrue(timer.state.value.fadingOut)
        assertFalse(timer.start(0))
        assertTrue(timer.state.value.fadingOut)
        assertTrue(timer.start(1))
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(1, restorations)
        assertEquals(0, pauses)
        advanceTimeBy(50_000L)
        runCurrent()
        assertEquals(2, restorations)
        assertEquals(1, pauses)
        assertFalse(timer.state.value.isActive)
        timer.stopAfterCurrentTrack()
        assertFalse(timer.onTrackTransition(Player.MEDIA_ITEM_TRANSITION_REASON_SEEK))
        assertTrue(timer.onTrackTransition(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO))
        assertFalse(timer.onTrackTransition(Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT))
        timer.stopAfterCurrentTrack()
        timer.onPlaybackStateChanged(Player.STATE_ENDED)
        assertFalse(timer.state.value.isActive)
    }
}
