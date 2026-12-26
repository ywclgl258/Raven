package com.raven.app.core.common

import com.raven.app.core.common.NativeScheduling as Scheduler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeSchedulingTest {
    @get:Rule val temp = TemporaryFolder()
    private val epochs = Scheduler.Epochs(1, 2, 3)

    @Test
    fun cancellationOfQueuedWorkDoesNotConsumeTheNextPermit() = runTest {
        val queue = NativeWorkQueue(1)
        val release = CompletableDeferred<Unit>()
        val first = async { queue.withPermit { release.await() } }
        val cancelled = async { queue.withPermit { error("Cancelled job was admitted") } }
        val next = async { queue.withPermit { 42 } }
        yield()
        cancelled.cancelAndJoin()
        assertFalse(next.isCompleted)
        release.complete(Unit)
        first.await()
        assertEquals(42, next.await())
        assertEquals(7, queue.withPermit { 7 })
    }

    @Test
    fun filteredPageContinuesOnceAndDoesNotAcceptAnOldCursor() {
        val window = Scheduler.begin(epochs, 0, 1, 1)
        try {
            assertEquals(1, window.requested)
            assertTrue(Scheduler.cursorProgress(window.handle, epochs, 1, "a", "b", false))
            assertEquals(Scheduler.Decision.Continue(4), Scheduler.advance(window.handle, epochs, 1, 4, true, true))
            assertFalse(Scheduler.cursorProgress(window.handle, epochs, 4, "b", "a", false))
            assertEquals(Scheduler.Decision.Commit, Scheduler.advance(window.handle, epochs, 4, null, false, false))
        } finally {
            assertTrue(Scheduler.close(window.handle))
        }
    }

    @Test
    fun duplicatePageCannotConsumeTheNextRequest() {
        val window = Scheduler.begin(epochs, 0, null, 2)
        try {
            val next = Scheduler.acceptPage(window.handle, epochs, 1, 7, true, true, "a", "b", false)
            assertEquals(Scheduler.PageResult(true, true, true, 7), next)
            assertFalse(Scheduler.acceptPage(window.handle, epochs, 1, 9, true, true, "b", "c", false).accepted)
            val stale = Scheduler.advance(window.handle, epochs.copy(session = 4), 7, null, false, false)
            assertEquals(Scheduler.Decision.Stale, stale)
        } finally {
            Scheduler.close(window.handle)
        }
    }

    @Test
    fun scopedCursorRequiresFreshTicketEvenWhenPageNumberRepeats() {
        val window = Scheduler.beginScoped(epochs, 0, 1, 2, "起点")
        try {
            val step = Scheduler.acceptScoped(window.handle, epochs, window.requested, window.ticket, 1, true, true, "下一页", false)
            assertTrue(step.accepted && step.continuing && step.more)
            assertEquals("下一页", step.cursor)
            assertTrue(step.ticket != window.ticket)
            val replay = Scheduler.acceptScoped(window.handle, epochs, 1, window.ticket, 1, true, true, "重复", false)
            assertFalse(replay.accepted)
        } finally {
            Scheduler.close(window.handle)
        }
    }

    @Test
    fun galleryCompletesOnlyAfterSavingTheClaimedPage() {
        val start = Scheduler.gallery(byteArrayOf(), "OPEN", 1, 1, 0, 0)
        val page = Scheduler.gallery(start.frame, "TAKE", 0, -1, 1, 0)
        assertEquals(0, page.index)
        assertFalse(page.complete)
        assertTrue(Scheduler.gallery(page.frame, "SAVED", 0, page.index, 2, 0).complete)
    }

    @Test
    fun forceRefreshOverridesSubscriptionCooldown() {
        assertTrue(Scheduler.subscription(1, false, false, 1L, 10L, "series"))
        assertFalse(Scheduler.subscription(1, false, true, 1L, 10L, "series"))
    }

    @Test
    fun fileTicketsAndResumeProbeReflectExistingFile() {
        val slot = Scheduler.acquireFile(1)
        try {
            assertTrue(slot.admitted && Scheduler.fileReady(slot.ticket))
        } finally {
            assertTrue(Scheduler.releaseFile(slot.ticket))
        }
        val reservation = Scheduler.reserveFile(0, 1)
        try {
            assertTrue(reservation.admitted)
            val folder = temp.newFolder()
            folder.resolve("page").writeText("x")
            val job = Scheduler.startFile("novel", "NOVEL", 1, folder.absolutePath, "PRIVATE", 1, 1L)
            try {
                val step = Scheduler.probeFile(job, true, listOf(Scheduler.FileUnit("page", 1)))
                assertEquals(1, step.done)
            } finally {
                assertTrue(Scheduler.closeFile(job))
            }
        } finally {
            Scheduler.returnFile(reservation.ticket)
        }
    }
}
