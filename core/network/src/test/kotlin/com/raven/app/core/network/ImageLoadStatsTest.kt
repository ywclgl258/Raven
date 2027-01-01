package com.raven.app.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageLoadStatsTest {

    @Test
    fun computesAverageAndFailuresWithinSlidingWindowAndExpiresOldEntries() {
        var now = 1_000_000L
        val stats = ImageLoadStats(windowMs = 600_000L, clockMs = { now })

        assertNull(stats.snapshot().averageMs)
        stats.record(100L, succeeded = true)
        now += 10_000L
        stats.record(300L, succeeded = true)
        stats.record(500L, succeeded = false)

        val mid = stats.snapshot()
        assertEquals(3, mid.sampleCount)
        assertEquals(200L, mid.averageMs)
        assertEquals(1, mid.failureCount)

        // Advance past window expiry for first sample only.
        now += 595_000L
        val late = stats.snapshot()
        assertEquals(2, late.sampleCount)
        assertEquals(300L, late.averageMs)
        assertEquals(1, late.failureCount)

        // Advance past all entries.
        now += 600_000L
        val empty = stats.snapshot()
        assertEquals(0, empty.sampleCount)
        assertNull(empty.averageMs)
        assertEquals(0, empty.failureCount)
    }
}
