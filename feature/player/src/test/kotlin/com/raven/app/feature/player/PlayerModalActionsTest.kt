package com.raven.app.feature.player

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Drives the real [PlayerViewModel] through [playerModalActions] so the modal-sheet action bundle
 * stays exercised without a UI host.
 *
 * Assertions read the session-local state and the fake playback port directly: `uiState` is a
 * `stateIn(WhileSubscribed)` flow, so it never emits without a collector.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerModalActionsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun harness() = PlayerTestHarness(mainDispatcherRule.dispatcher)

    @Test
    fun `speed bundle updates the session speed and resets it back`() = runTest {
        val h = harness()
        val vm = h.createViewModel(SiteRegistry(emptyList()))
        val actions = playerModalActions(vm)

        actions.sheets.setSessionSpeed(1.75f)
        advanceUntilIdle()
        assertEquals(1.75f, vm.localState.value.ui.sessionUserSpeed)
        assertEquals(1.75f, vm.playback.state.value.playbackSpeed)

        actions.sheets.resetSessionSpeedToDefault()
        advanceUntilIdle()
        assertNull(vm.localState.value.ui.sessionUserSpeed)
    }

    @Test
    fun `playback bundle toggles play pause and seeks by a delta`() = runTest {
        val h = harness()
        val vm = h.createViewModel(SiteRegistry(emptyList()), initialArgs = sampleLaunchArgs())
        val actions = playerModalActions(vm)

        actions.transport.togglePlayPause()
        advanceUntilIdle()
        assertTrue(vm.playback.state.value.isPlaying)

        val before = vm.playback.state.value.positionMs
        actions.transport.seekBy(5_000L)
        advanceUntilIdle()
        assertEquals(before + 5_000L, vm.playback.state.value.positionMs)
    }

    @Test
    fun `diagnostics and lock bundles flip their flags`() = runTest {
        val h = harness()
        val vm = h.createViewModel(SiteRegistry(emptyList()))
        val actions = playerModalActions(vm)

        actions.transport.setDiagnosticsHudVisible(true)
        advanceUntilIdle()
        assertTrue(vm.localState.value.ui.showDiagnosticsHud)
        actions.transport.setDiagnosticsHudVisible(false)
        advanceUntilIdle()
        assertFalse(vm.localState.value.ui.showDiagnosticsHud)

        actions.sheets.setLocked(true)
        advanceUntilIdle()
        assertTrue(vm.localState.value.ui.isLocked)
        actions.sheets.setLocked(false)
        advanceUntilIdle()
        assertFalse(vm.localState.value.ui.isLocked)
    }

    @Test
    fun `loop bundle records loop points through the engine port`() = runTest {
        val h = harness()
        val vm = h.createViewModel(SiteRegistry(emptyList()), initialArgs = sampleLaunchArgs())
        val actions = playerModalActions(vm)

        actions.loop.setLoopA(10_000L)
        advanceUntilIdle()
        assertTrue(vm.playback.state.value.loopRange.hasStart)
        assertEquals(10_000L, vm.playback.state.value.loopRange.startMs)

        actions.loop.clearLoop()
        advanceUntilIdle()
        assertFalse(vm.playback.state.value.loopRange.hasStart)
    }

    @Test
    fun `queue bundle forwards repeat and shuffle to the extras`() = runTest {
        val h = harness()
        val vm = h.createViewModel(SiteRegistry(emptyList()))
        val actions = playerModalActions(vm)

        actions.queue.setQueueRepeatMode(QueueRepeatMode.ONE)
        advanceUntilIdle()
        assertEquals(QueueRepeatMode.ONE, vm.localState.value.queueRepeatMode)

        actions.queue.setQueueShuffle(true)
        advanceUntilIdle()
        assertTrue(vm.localState.value.queueShuffle)
    }

    private fun sampleLaunchArgs() = PlayerLaunchArgs(
        siteId = SiteId.R34V,
        mediaId = "video-1",
        url = "https://r34v.example/video/video-1",
    )
}

