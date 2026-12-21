package com.raven.app.core.media.playback

import androidx.media3.common.Player
import com.raven.app.core.common.RustParsers
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackServicePlanTest {
    private fun verify(signal: PlaybackSignal): ServicePlan {
        val local = signal.local()
        assertEquals(signal.toString(), if (RustParsers.available) local else null, signal.native())
        return local
    }

    @Test
    fun nativeHandoffCoversRepeatStartsMissingItemsTerminalStatesAndLocalMedia() {
        val flags = listOf(false, true)
        for (state in listOf(Player.STATE_IDLE, Player.STATE_BUFFERING, Player.STATE_READY, Player.STATE_ENDED)) {
            verify(PlaybackSignal.PlayerState(state))
            for (present in flags) for (active in flags) {
                verify(PlaybackSignal.VideoStart(present, active, state))
                for (ready in flags) for (offline in flags) {
                    verify(PlaybackSignal.Handoff(state, ready, present, active, offline))
                }
            }
        }
        val local = PlaybackSignal.Handoff(Player.STATE_BUFFERING, true, true, false, true)
        assertEquals(ServiceAction.START_LOCAL, verify(local).action)
        assertEquals(ServiceAction.RETAIN, verify(local.copy(active = true)).action)
        assertEquals(ServiceAction.REJECT, verify(local.copy(ready = false)).action)
        assertEquals(ServiceAction.STOP, verify(PlaybackSignal.VideoStart(true, true, Player.STATE_ENDED)).action)
    }

    @Test
    fun revocationSuppressesStaleCheckpointsAndIgnoresOldSettings() {
        val flags = listOf(false, true)
        for (current in flags) {
            verify(PlaybackSignal.AudioRemoved(current))
            for (flag in flags) {
                verify(PlaybackSignal.AudioAttach(current, flag))
                verify(PlaybackSignal.Settings(current, flag))
                verify(PlaybackSignal.Pause(current, flag))
                verify(PlaybackSignal.Progress(current, flag))
            }
        }
        assertEquals(ServicePlan(ServiceAction.POLL, 5_000L), verify(PlaybackSignal.Progress(true, true)))
        assertEquals(ServiceAction.IGNORE, verify(PlaybackSignal.Progress(false, true)).action)
        assertEquals(ServiceAction.IGNORE, verify(PlaybackSignal.Settings(false, false)).action)
        assertEquals(ServiceAction.CHECKPOINT, verify(PlaybackSignal.Pause(true, false)).action)
        assertEquals(ServiceAction.IGNORE, verify(PlaybackSignal.Pause(false, false)).action)
        assertEquals(ServiceAction.IGNORE, verify(PlaybackSignal.AudioRemoved(true)).action)
    }
}
