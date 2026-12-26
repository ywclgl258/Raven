package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadPlanningTest {
    @Test
    fun bulkActionsRespectEngineOwnershipStatusAndRequestedIds() {
        val tasks = DownloadKind.entries.flatMap { kind ->
            DownloadStatus.entries.map { status ->
                val id = "${kind.name}-${status.name}"
                DownloadItem(id, SiteId.EVERIA, id, "", "Local", kind = kind, status = status)
            }
        }
        val requested = listOf("NOVEL-FAILED", "AUDIO-QUEUED", "VIDEO-FAILED", "NOVEL-FAILED")
        assertEquals(
            listOf("VIDEO-FAILED", "NOVEL-FAILED"),
            DownloadBatch.RETRY_FAILED.select(tasks, requested).map { it.id },
        )
        assertEquals(emptyList<DownloadItem>(), DownloadBatch.RETRY_FAILED.select(tasks, emptyList()))
        assertEquals(6, DownloadBatch.PAUSE_GALLERIES.select(tasks).size)
        assertEquals(6, DownloadBatch.PENDING_FILES.select(tasks).size)
        for (batch in DownloadBatch.entries) {
            val ids = if (batch == DownloadBatch.RETRY_FAILED) requested else null
            assertEquals(if (RustParsers.available) batch.local(tasks, ids) else null, batch.native(tasks, ids))
        }
    }

    @Test
    fun selectiveRescanDoesNotCompleteAnOutstandingWholeBookRequest() {
        val record = DiskSidecarRecord(
            kind = DownloadKind.PHOTO, siteId = SiteId.EVERIA, mediaId = "set",
            totalPages = 7, completedPages = 3, declaredSelection = listOf(5, 2, 5),
            intactSelection = listOf(4), validPages = listOf(2, 5),
        )
        val waiting = DownloadItem(
            "set", record.siteId, record.mediaId, "", "Set", kind = record.kind, status = DownloadStatus.RETRY_WAIT,
        )
        fun verify(previous: DownloadItem?, expected: GalleryScanProjection) {
            assertEquals(expected, resolveGalleryScanProjection(record, previous))
            if (RustParsers.available) assertEquals(expected, record.rustScanProjection(previous))
        }
        verify(null, GalleryScanProjection(DownloadStatus.COMPLETED, listOf(2, 4, 5), 3))
        verify(waiting, GalleryScanProjection(DownloadStatus.RETRY_WAIT, emptyList(), 3))
        verify(
            waiting.copy(selectedPages = listOf(3, 4, 5)),
            GalleryScanProjection(DownloadStatus.RETRY_WAIT, listOf(2, 3, 4, 5), 3),
        )
    }

    @Test
    fun repairDoesNotExpandSelectionToUnrelatedDamage() {
        val audit = GalleryAudit(6, listOf(1, 2, 6), listOf(4, 3), listOf(5, 4), 20L)
        assertEquals(GalleryScanProjection(DownloadStatus.QUEUED, listOf(3, 4, 5), 0), audit.repairPlan(emptyList()))
        assertEquals(GalleryScanProjection(DownloadStatus.QUEUED, listOf(1, 5), 0), audit.repairPlan(listOf(1, 5)))
        assertEquals(GalleryScanProjection(DownloadStatus.COMPLETED, listOf(1, 6), 0), audit.repairPlan(listOf(1, 6)))
    }

    @Test
    fun galleryOrderPreservesInsertionOrderOnTiesAndDoesNotOverflow() {
        val rows = listOf(
            DownloadQueueEntry("z", priority = 7, createdAt = 5),
            DownloadQueueEntry("a", priority = 7, createdAt = 5),
            DownloadQueueEntry("urgent", priority = Int.MAX_VALUE, createdAt = Long.MAX_VALUE),
            DownloadQueueEntry("old", priority = 7, createdAt = Long.MIN_VALUE),
            DownloadQueueEntry("deferred", priority = Int.MIN_VALUE, createdAt = 0),
        )
        assertEquals(listOf("urgent", "old", "z", "a", "deferred"), rows.orderedForDownload())
    }

    @Test
    fun videoOrderUsesLocalStringForFinalTie() {
        val rows = listOf(
            DownloadQueueEntry("z", 4, 40, "z"),
            DownloadQueueEntry("a", 4, 40, "a"),
            DownloadQueueEntry("b", 4, 10, "b"),
        )
        assertEquals(listOf("b", "a", "z"), rows.orderedForDownload())
    }

    @Test
    fun pageSelectionIsASortedSnapshotAndPreservesInvalidPagesForValidation() {
        val selected = mutableListOf(12, 3, 4, 3, Int.MAX_VALUE, 0, -1, 1, 4)
        val normalized = selected.orderedDownloadPages()
        selected.clear()
        assertEquals(listOf(-1, 0, 1, 3, 4, 12, Int.MAX_VALUE), normalized)
        assertEquals(emptyList<Int>(), selected.orderedDownloadPages())
        assertEquals(listOf(1, 2, 3), linkedSetOf(3, 1, 2).orderedDownloadPages())
    }
}
