package com.raven.app.feature.library

import com.raven.app.core.database.dao.ReadingSessionDailyRow
import com.raven.app.core.model.ReadingSessionKind
import com.raven.app.core.model.ReadingTimeStat
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsChartsAggregationTest {
    private val now = 1_700_000_000_000L
    private val today = Math.floorDiv(now, DAY_MILLIS) * DAY_MILLIS

    @Test
    fun `daily activity buckets merge reading duration into matching day`() {
        val rows = listOf(
            dailyRow("c1", ReadingSessionKind.COMIC, today, 120_000L, 5),
            dailyRow("n1", ReadingSessionKind.NOVEL, today, 60_000L, 3),
            dailyRow("c2", ReadingSessionKind.COMIC, today - 2L * DAY_MILLIS, 60_000L, 2),
        )

        val points = buildDailyActivityBuckets(listOf(now), now, 7, rows)

        assertEquals(7, points.size)
        assertEquals(1, points.last().count)
        assertEquals(180_000L, points.last().readingDurationMs)
        assertEquals(60_000L, points[points.size - 3].readingDurationMs)
        assertEquals(0L, points.first().readingDurationMs)
    }

    @Test
    fun `reading daily points align the bucket window and keep pages`() {
        val rows = listOf(
            dailyRow("c1", ReadingSessionKind.COMIC, today - DAY_MILLIS, 60_000L, 4),
            dailyRow("c2", ReadingSessionKind.COMIC, today - DAY_MILLIS, 30_000L, 2),
            dailyRow("n1", ReadingSessionKind.NOVEL, today, 20_000L, 1),
        )

        val points = buildReadingDailyPoints(rows, now, 7)

        assertEquals(7, points.size)
        assertEquals(today, points.last().dayStartEpochMs)
        assertEquals(20_000L, points.last().durationMs)
        assertEquals(1, points.last().pagesRead)
        assertEquals(90_000L, points[points.size - 2].durationMs)
        assertEquals(6, points[points.size - 2].pagesRead)
        assertEquals(0L, points.first().durationMs)
    }

    @Test
    fun `reading kind shares split comic and novel durations`() {
        val entries = listOf(
            ReadingBookEntry(ReadingTimeStat(SiteId.MANGACOPY, "c1", "Comic", 300_000L), ReadingTimeKind.COMIC),
            ReadingBookEntry(ReadingTimeStat(SiteId.MANGACOPY, "n1", "Novel", 100_000L), ReadingTimeKind.NOVEL),
        )

        val shares = buildReadingKindShares(entries)

        assertEquals(listOf(ReadingTimeKind.COMIC, ReadingTimeKind.NOVEL), shares.map { it.kind })
        assertEquals(0.75f, shares.first().fraction, 0.0001f)
        assertEquals(100_000L, shares.last().durationMs)
        assertTrue(buildReadingKindShares(emptyList()).isEmpty())
    }

    @Test
    fun `rolling ranges align with their utc day buckets`() {
        val today = Math.floorDiv(now, DAY_MILLIS) * DAY_MILLIS
        assertEquals(today - 6L * DAY_MILLIS, StatsTimeRange.LAST_7_DAYS.startEpochMs(now))
        assertEquals(today - 29L * DAY_MILLIS, StatsTimeRange.LAST_30_DAYS.startEpochMs(now))
        assertEquals(today - 13L * DAY_MILLIS, StatsTimeRange.ALL.chartWindowStartEpochMs(now))
        assertEquals(null, StatsTimeRange.ALL.startEpochMs(now))
    }

    private fun dailyRow(mediaId: String, mediaKind: String, dayStartMs: Long, durationMs: Long, pagesRead: Int) =
        ReadingSessionDailyRow(
            siteId = SiteId.MANGACOPY.value,
            mediaId = mediaId,
            mediaKind = mediaKind,
            dayStartMs = dayStartMs,
            durationMs = durationMs,
            pagesRead = pagesRead,
        )
}
