package com.raven.app.feature.library

import com.raven.app.core.database.dao.ReadingSessionDailyRow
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
            ReadingSessionDailyRow(dayStartMs = today, durationMs = 120_000L, pagesRead = 5),
            ReadingSessionDailyRow(dayStartMs = today - 2L * DAY_MILLIS, durationMs = 60_000L, pagesRead = 2),
        )

        val points = buildDailyActivityBuckets(listOf(now), now, 7, rows)

        assertEquals(7, points.size)
        assertEquals(1, points.last().count)
        assertEquals(120_000L, points.last().readingDurationMs)
        assertEquals(60_000L, points[points.size - 3].readingDurationMs)
        assertEquals(0L, points.first().readingDurationMs)
    }

    @Test
    fun `reading daily points align the bucket window and keep pages`() {
        val rows = listOf(ReadingSessionDailyRow(dayStartMs = today - DAY_MILLIS, durationMs = 90_000L, pagesRead = 4))

        val points = buildReadingDailyPoints(rows, now, 7)

        assertEquals(7, points.size)
        assertEquals(today, points.last().dayStartEpochMs)
        assertEquals(90_000L, points[points.size - 2].durationMs)
        assertEquals(4, points[points.size - 2].pagesRead)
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
}
