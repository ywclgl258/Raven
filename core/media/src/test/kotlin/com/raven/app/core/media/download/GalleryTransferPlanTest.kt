package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryTransferPlanTest {
    private val initial = DownloadItem(
        "set", SiteId.EVERIA, "set", "", "Set", kind = DownloadKind.PHOTO,
        status = DownloadStatus.QUEUED, downloadedBytes = 700L, selectedPages = listOf(4, 2),
    )
    private val failure = ClassifiedDownloadFailure(DownloadErrorCategory.RATE_LIMITED, "retry", true, 900L)

    @Test
    fun planningValidatesBeforeDispatchAndStaggersOnlyNecessaryWorkers() {
        for ((selection, workers) in listOf(
            listOf(4, 2, 4) to 8, emptyList<Int>() to 3, listOf(1) to -5,
            listOf(0, 2) to 2, listOf(5) to 3,
        )) {
            val expected = GalleryTransferPlan.local(4, selection, workers)
            assertEquals(expected, GalleryTransferPlan.create(4, selection, workers))
            val native = GalleryTransferPlan.native(4, selection, workers)
            assertEquals(if (RustParsers.available) expected else null, native)
        }
        val two = GalleryTransferPlan.create(4, listOf(4, 2, 4), 3)
        assertEquals(listOf(2, 4), two.pages)
        assertEquals(listOf(0L, 80L), two.workerDelays)
        assertEquals(emptyList<Int>(), GalleryTransferPlan.create(4, listOf(5), 2).pages)
    }

    private fun DownloadItem.checked(step: GalleryStep): GalleryChange {
        val expected = localGalleryChange(step, updatedAt + 1)
        val native = nativeGalleryChange(step, updatedAt + 1)
        assertEquals(if (RustParsers.available) expected else null, native)
        return galleryChange(step, updatedAt + 1).also { assertEquals(expected, it) }
    }

    private fun DownloadItem.advance(step: GalleryStep) = checkNotNull(checked(step).task)

    @Test
    fun downloadedBytesNeverRegressWhileRepairPromotesSelectionToCompleteBook() {
        val begin = initial.advance(GalleryStep.Claim).advance(GalleryStep.Begin(2))
        val first = begin.checked(GalleryStep.Page(0L, 120L))
        assertEquals(120L, first.sessionBytes)
        val saved = checkNotNull(first.task)
        assertEquals(700L, saved.downloadedBytes)
        assertEquals(0.5f, saved.progressFraction)
        val second = saved.advance(GalleryStep.Page(first.sessionBytes, 800L))
        assertEquals(920L, second.downloadedBytes)
        assertNull(second.checked(GalleryStep.Page(920L, 1L)).task)
        val requested = listOf(2, 4)
        val subset = GalleryAudit(4, requested, listOf(1, 3), emptyList(), 920L)
        val partial = second.advance(GalleryStep.Commit(requested, subset))
        assertEquals(requested, partial.selectedPages)
        assertEquals(2, partial.totalUnits)
        val repaired = second.advance(GalleryStep.Commit(requested, subset.copy(validPages = (1..4).toList(), totalBytes = 3000L)))
        assertEquals(DownloadStatus.COMPLETED, repaired.status)
        assertEquals(3000L, repaired.downloadedBytes)
        assertEquals(4, repaired.completedUnits)
        assertEquals(emptyList<Int>(), repaired.selectedPages)
        assertNull(second.checked(GalleryStep.Commit(requested, subset.copy(validPages = listOf(2)))).task)
    }

    @Test
    fun pausedAndCompletedRowsRejectLateCallbacksAndRetryChecksDeadline() {
        val running = initial.advance(GalleryStep.Claim)
        val wait = running.advance(GalleryStep.Wait(failure))
        assertEquals(900L, wait.retryAtEpochMs)
        assertNull(wait.checked(GalleryStep.RetryDue(899L)).task)
        assertEquals(DownloadStatus.QUEUED, wait.advance(GalleryStep.RetryDue(900L)).status)
        val paused = wait.advance(GalleryStep.Pause("paused"))
        assertEquals("paused", paused.errorMessage)
        assertNull(paused.retryAtEpochMs)
        assertNull(paused.checked(GalleryStep.RetryDue(900L)).task)
        val events = listOf(
            GalleryStep.Claim, GalleryStep.Begin(3), GalleryStep.Page(1, 2), GalleryStep.Interrupted,
            GalleryStep.Fail(failure), GalleryStep.Wait(failure), GalleryStep.Resume,
            GalleryStep.Pause(null), GalleryStep.Retry, GalleryStep.RetryDue(900L),
        )
        DownloadStatus.entries.forEach { status ->
            events.forEach { step -> initial.copy(status = status, retryAtEpochMs = 900L).checked(step) }
        }
        assertEquals(DownloadStatus.QUEUED, paused.advance(GalleryStep.Resume).status)
        assertEquals(DownloadStatus.QUEUED, running.advance(GalleryStep.Interrupted).status)
        val failed = running.advance(GalleryStep.Fail(failure))
        assertNull(failed.retryAtEpochMs)
        assertEquals(DownloadStatus.QUEUED, failed.advance(GalleryStep.Retry).status)
    }
}
