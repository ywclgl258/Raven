package com.raven.app.core.database.repository

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.GalleryPriorityRow
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadQueueSnapshotTest {
    private fun row(id: String, status: DownloadStatus, priority: Int = 0, created: Long = 10L) =
        DownloadItem(
            id, SiteId.EVERIA, id, "", id, kind = DownloadKind.PHOTO, status = status,
            priority = priority, createdAt = created,
        ).toEntity()

    @Test
    fun recoveryAndNotificationUseOneSnapshotButTheirPriorityRulesDiffer() {
        val failure = row("disk", DownloadStatus.FAILED).copy(errorCategory = DownloadErrorCategory.STORAGE)
        val rows = listOf(
            failure, row("running", DownloadStatus.DOWNLOADING),
            row("retry1", DownloadStatus.RETRY_WAIT, Int.MAX_VALUE),
            row("completed", DownloadStatus.COMPLETED, Int.MAX_VALUE),
            row("queue", DownloadStatus.QUEUED, 5, Long.MIN_VALUE),
            row("tie", DownloadStatus.QUEUED, 5, Long.MIN_VALUE),
            row("retry2", DownloadStatus.RETRY_WAIT),
        )
        val state = rows.gallerySnapshot()
        assertEquals(3, state.runnableCount)
        assertEquals("running", state.primary?.id)
        assertEquals("queue", state.next?.id)
        assertEquals(listOf("retry1", "retry2"), state.retries.map { it.id })
        assertEquals("disk", listOf(failure).gallerySnapshot().primary?.id)
        assertNull(rows.take(0).gallerySnapshot().next)
        assertNull(rows.take(0).gallerySnapshot().primary)
    }

    @Test
    fun projectedOrderMatchesTheFullEntityAlgorithmForBothMoveDirections() {
        val tasks = listOf(
            row("gone", DownloadStatus.CANCELLED, 99),
            row("running", DownloadStatus.DOWNLOADING, 3),
            row("first", DownloadStatus.PAUSED, 8),
            row("a", DownloadStatus.QUEUED, 3),
            row("b", DownloadStatus.QUEUED, 3),
            row("retry", DownloadStatus.RETRY_WAIT, 0),
        )
        val projected = listOf(2, 1, 3, 4, 5).map { i -> GalleryPriorityRow(tasks[i].id, tasks[i].priority) }
        for (row in projected) for (delta in listOf(-4, -2, -1, 1, 2, 4, Int.MAX_VALUE, Int.MIN_VALUE)) {
            val expected = tasks.galleryPriorities(row.id, delta)
            assertEquals(expected.takeIf { RustParsers.available }, projected.nativePriorityChanges(row.id, delta))
        }
    }

    @Test
    fun priorityMoveSkipsTerminalRowsAndWritesOnlyChangedRanks() {
        val rows = listOf(
            row("final", DownloadStatus.CANCELLED, Int.MAX_VALUE),
            row("pinned", DownloadStatus.PAUSED, 3),
            row("older", DownloadStatus.QUEUED, 2, 7),
            row("later", DownloadStatus.RETRY_WAIT, 1),
            row("done", DownloadStatus.COMPLETED, 50),
        )
        assertEquals(mapOf("later" to 2, "older" to 1), rows.galleryPriorities("later", -1))
        assertTrue(rows.galleryPriorities("final", 1).isEmpty())
        assertTrue(rows.galleryPriorities("done", 1).isEmpty())
        assertTrue(rows.galleryPriorities("later", 1).isEmpty())
        assertTrue(rows.galleryPriorities("older", Int.MAX_VALUE).isEmpty())
        assertTrue(rows.galleryPriorities("missing", -1).isEmpty())
    }
}
