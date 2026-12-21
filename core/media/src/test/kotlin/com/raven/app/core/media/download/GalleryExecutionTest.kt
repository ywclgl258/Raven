package com.raven.app.core.media.download

import com.raven.app.core.media.download.GalleryOperation.*
import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryExecutionTest {
    @Test
    fun fullAndPartialDownloadsCommitBeforeNotifying() {
        val full = generateSequence(CLAIM) { if (it == DONE) null else it.next(GalleryOutcome.OK) }.take(12).toList()
        assertEquals(listOf(CLAIM, PREPARE, BEGIN, TRANSFER, FLUSH, COMMIT, RECOVERY, COMPLETE, NOTIFY, DONE), full)
        assertEquals(COMPLETE, COMMIT.next(GalleryOutcome.PARTIAL))
        assertEquals(DONE, COMPLETE.next(GalleryOutcome.STALE))
    }

    @Test
    fun interruptedTransfersKeepOutcomeAcrossFlush() {
        val exits = mapOf(
            GalleryOutcome.STALE to DONE,
            GalleryOutcome.CANCELLED to REQUEUE,
            GalleryOutcome.WAIT to RETRY,
            GalleryOutcome.ERROR to FAIL,
        )
        exits.forEach { (outcome, termination) ->
            val flush = TRANSFER.next(outcome)
            assertEquals(FLUSH, flush)
            assertEquals(termination, flush.next(outcome))
        }
    }
}
