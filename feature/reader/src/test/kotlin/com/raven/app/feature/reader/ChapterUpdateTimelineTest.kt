package com.raven.app.feature.reader

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterUpdateTimelineTest {

    private fun chapter(id: String, title: String, date: String?): MediaItem = MediaItem(
        siteId = SiteId.MANGACOPY,
        id = id,
        url = "https://example.com/$id",
        kind = MediaKind.SERIAL_COMIC,
        title = title,
        dateLabel = date,
    )

    @Test
    fun parseChapterDateEpochDayHandlesCommonFormatsAndRejectsInvalid() {
        val iso = parseChapterDateEpochDay("2026-12-01T10:30:00Z")
        val dash = parseChapterDateEpochDay("2026-12-01")
        val slash = parseChapterDateEpochDay("2026/12/1")
        val dot = parseChapterDateEpochDay("2026.12.01")
        assertNotNull(iso)
        assertEquals(iso, dash)
        assertEquals(iso, slash)
        assertEquals(iso, dot)

        assertNull(parseChapterDateEpochDay("昨天"))
        assertNull(parseChapterDateEpochDay("2026-02-30"))
        assertNull(parseChapterDateEpochDay(""))
        assertNull(parseChapterDateEpochDay(null))
    }

    @Test
    fun buildChapterUpdateTimelineAggregatesSameDayAndComputesIntervals() {
        val today = requireNotNull(parseChapterDateEpochDay("2026-12-20"))
        val chapters = listOf(
            chapter("4", "第4话", "2026-12-15"),
            chapter("3", "第3话", "2026-12-15"),
            chapter("2", "第2话", "2026-12-08"),
            chapter("1", "第1话", "2026-12-01"),
            chapter("0", "番外", "未知日期"),
        )
        val timeline = buildChapterUpdateTimeline(chapters, todayEpochDay = today)
        assertEquals(3, timeline.days.size)
        assertEquals("2026-12-15", timeline.days.first().dateLabel)
        assertEquals(2, timeline.days.first().chapterCount)
        assertEquals(listOf(7, 7), timeline.intervalsDays)
        assertEquals(7.0, timeline.averageIntervalDays!!, 0.001)
        assertEquals(5, timeline.daysSinceLastUpdate)
    }
}
