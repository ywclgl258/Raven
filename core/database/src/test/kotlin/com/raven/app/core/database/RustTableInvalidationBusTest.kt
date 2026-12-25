package com.raven.app.core.database

import com.raven.app.core.common.CustomAppDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RustTableInvalidationBusTest {
    @Test
    fun firstSubscriptionIsImmediateAndBurstKeepsTrailingChange() = runTest {
        val dispatchers = CustomAppDispatchers(io = UnconfinedTestDispatcher(testScheduler))
        val bus = RustTableInvalidationBus(throttleMs = 120L)
        var changes = 0
        val observed = mutableListOf<Int>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            bus.observe(setOf("watch_progress"), dispatchers) { changes }.collect { observed += it }
        }
        assertEquals("first emission must not wait for the throttle window", listOf(0), observed)

        repeat(5) {
            changes++
            bus.notifyCommitted(listOf("watch_progress"))
        }
        assertEquals("burst inside the window must coalesce", listOf(0), observed)

        advanceUntilIdle()
        assertEquals("trailing change must be observed once", listOf(0, 5), observed)
        job.cancel()
    }

    @Test
    fun lowFrequencyTableEmitsEveryCommitImmediately() = runTest {
        val dispatchers = CustomAppDispatchers(io = UnconfinedTestDispatcher(testScheduler))
        val bus = RustTableInvalidationBus(throttleMs = 120L)
        var changes = 0
        val observed = mutableListOf<Int>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            bus.observe(setOf("favorites"), dispatchers) { changes }.collect { observed += it }
        }
        assertEquals(listOf(0), observed)

        repeat(3) {
            changes++
            bus.notifyCommitted(listOf("favorites"))
        }
        assertEquals(listOf(0, 1, 2, 3), observed)
        job.cancel()
    }

    @Test
    fun zeroThrottleDisablesCoalescingForHighFrequencyTables() = runTest {
        val dispatchers = CustomAppDispatchers(io = UnconfinedTestDispatcher(testScheduler))
        val bus = RustTableInvalidationBus(throttleMs = 0L)
        var changes = 0
        val observed = mutableListOf<Int>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            bus.observe(setOf("media_tag_cache"), dispatchers) { changes }.collect { observed += it }
        }
        assertEquals(listOf(0), observed)

        repeat(3) {
            changes++
            bus.notifyCommitted(listOf("media_tag_cache"))
        }
        assertEquals(listOf(0, 1, 2, 3), observed)
        job.cancel()
    }
}
