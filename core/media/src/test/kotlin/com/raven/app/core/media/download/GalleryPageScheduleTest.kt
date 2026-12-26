package com.raven.app.core.media.download

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GalleryPageScheduleTest {
    private val plan = GalleryTransferPlan.create(12, listOf(2, 7, 10), 2)

    @Test
    fun cancellingCooldownLeavesNoClaimsInReplacementSession() = runTest {
        val schedule = GalleryPageSchedule(plan) { testScheduler.currentTime }
        assertEquals(0, schedule.next(0))
        schedule.rateLimited(0, 15_000)
        val pending = async { schedule.next(1) }
        testScheduler.runCurrent()
        assertFalse(pending.isCompleted)
        pending.cancelAndJoin()
        assertFalse(schedule.complete)
        assertEquals(0, GalleryPageSchedule(plan).next(1))
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun retryAfterBlocksSiblingAndRetainsFailedSelection() = runTest {
        val schedule = GalleryPageSchedule(plan) { testScheduler.currentTime }
        assertEquals(0, schedule.next(0))
        assertEquals(1, schedule.next(1))
        schedule.rateLimited(0, 2500)
        schedule.saved(1, 1, accepted = true)
        val next = async { schedule.next(1) }
        testScheduler.advanceTimeBy(2000)
        assertFalse(next.isCompleted)
        schedule.rateLimited(0, 1500)
        assertEquals(2, next.await())
        assertEquals(3500L, testScheduler.currentTime)
        assertEquals(0, schedule.next(0))
        schedule.saved(0, 0, accepted = true)
        assertFalse(schedule.complete)
        schedule.saved(1, 2, accepted = true)
        assertTrue(schedule.complete)
        assertNull(schedule.next(0))
    }

    @Test
    fun rejectedProgressInvalidatesAllWorkersButLeavesNextClaimFresh() = runTest {
        val schedule = GalleryPageSchedule(plan)
        assertEquals(0, schedule.next(0))
        schedule.saved(0, 0, accepted = false)
        assertNull(schedule.next(1))
        assertFalse(schedule.complete)
        assertEquals(0, GalleryPageSchedule(plan).next(1))
    }
}
