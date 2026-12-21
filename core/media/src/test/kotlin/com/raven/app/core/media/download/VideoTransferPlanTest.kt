@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import androidx.media3.exoplayer.offline.Download
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoTransferPlanTest {
    private val waiting = VideoDownloadEngine.STOP_REASON_WAITING_TURN

    @Test
    fun scheduleRespectsActiveAndPendingSlotsPausedRowsAndStableOrder() {
        val rows = listOf(
            VideoQueueRow("late", Download.STATE_STOPPED, waiting, false, 1, 10),
            VideoQueueRow("z", Download.STATE_STOPPED, waiting, false, 2, 3),
            VideoQueueRow("a", Download.STATE_STOPPED, waiting, false, 2, 3),
            VideoQueueRow("older", Download.STATE_STOPPED, waiting, false, 2, 2),
            VideoQueueRow("manual", Download.STATE_STOPPED, VideoDownloadEngine.STOP_REASON_MANUAL_PAUSE, false, 99, 1),
            VideoQueueRow("removed", Download.STATE_STOPPED, waiting, true, 99, 1),
            VideoQueueRow("active", Download.STATE_DOWNLOADING, 0, false, 0, 1),
            VideoQueueRow("queued", Download.STATE_QUEUED, 0, false, 0, 1),
            VideoQueueRow("restarting", Download.STATE_RESTARTING, 0, false, 0, 1),
        )
        val snapshot = VideoQueueSnapshot(rows, reservations = 1, maxParallel = 6)
        assertEquals(listOf("older", "a"), snapshot.plan().ids)
        assertEquals(emptyList<String>(), VideoQueueSnapshot(rows, 1, 4).plan().ids)
        assertEquals(listOf("late", "older", "a", "z"), snapshot.plan("late").ids)
        assertEquals(listOf("older", "a", "late", "z"), snapshot.plan("late", 1).ids)
        assertEquals(VideoQueueDecision(false, emptyList()), snapshot.plan("manual"))
        assertEquals(VideoQueueDecision(true, emptyList()), snapshot.plan("older"))
        for (id in listOf(null, "older", "a", "late", "removed", "missing")) {
            for (delta in listOf(null, -1, 1, Int.MIN_VALUE, Int.MAX_VALUE)) {
                val native = snapshot.nativePlan(id, delta)
                assertEquals(if (RustParsers.available) snapshot.localPlan(id, delta) else null, native)
            }
        }
    }

    @Test
    fun media3ProgressAndNotificationsShareStateAndClamping() {
        val states = listOf(
            Download.STATE_STOPPED to waiting,
            Download.STATE_STOPPED to VideoDownloadEngine.STOP_REASON_MANUAL_PAUSE,
            Download.STATE_QUEUED to 0,
            Download.STATE_RESTARTING to 0,
            Download.STATE_COMPLETED to 0,
            Download.STATE_FAILED to 0,
            Download.STATE_REMOVING to 0,
            Download.STATE_DOWNLOADING to 0,
        )
        val batch = states.map { (state, reason) -> VideoTransfer(state, reason, Float.NaN, 110L, 100L) }
        val plan = batch.transferPlan()
        assertEquals(batch.lastIndex, plan.primary)
        assertEquals(3, plan.activeCount)
        assertEquals(99, plan.displayPercent)
        assertEquals(DownloadStatus.DOWNLOADING, plan.status)
        val samples = listOf(batch) + batch.flatMap { row ->
            listOf(
                listOf(row), listOf(row.copy(percent = -1f, length = -1L, bytes = -1L)),
                listOf(row.copy(percent = 15.5f)), listOf(row.copy(percent = Float.POSITIVE_INFINITY)),
            )
        }
        for (rows in samples) {
            val expected = rows.localTransferPlan(0.41f, 900L)
            val actual = rows.nativeTransferPlan(0.41f, 900L)
            assertEquals(if (RustParsers.available) expected else null, actual)
        }
    }
}
