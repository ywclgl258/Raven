package com.raven.app.sites.video

import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoFilterInteropTest {
    private fun item(label: String?, duration: Int = 90, rating: Float = 4f) = MediaItem(
        SiteId.IWARA, label.orEmpty(), "https://example.test/", MediaKind.VIDEO, "Title",
        dateLabel = label, durationSeconds = duration, rating = rating,
    )

    @Test
    fun batchDatesKeepRelativeEnglishLeapAndUnknownLabelSemantics() {
        val today = requireNotNull(MediaDateParser.parseIsoDateToEpochDay("2024-03-01"))
        val items = listOf(
            item("2024年02月29日"), item("2023-02-29"), item("Feb 29, 2024"), item("01/03/2024"),
            item("yesterday"), item("1 天前"), item("2 weeks ago"), item("2024/03/01"), item(null),
            item("today", 121), item("yesterday", 119, 2f), item("today", 60, 3f),
        )
        val ranges = listOf(
            "2024-03-01" to "2024-02-29", null to "2024-02-29", "2024-03-01" to null,
            "2024-02-31" to "invalid", null to null,
        )
        for ((start, end) in ranges) {
            val expected = items.filter {
                (it.durationSeconds ?: 0) in 60..120 && (it.rating ?: 0f) >= 3f &&
                    MediaDateParser.matchesDateRange(it.dateLabel, start, end, today)
            }
            if (RustParsers.available) {
                assertEquals(expected, VideoSiteFilters.nativeLocalFilters(items, 60, 120, 3, start, end, today))
            }
        }
    }

    @Test
    fun publicPathHandlesReversedDatesAndOptionalFilters() {
        val items = listOf(item("2024-02-29"), item("2024-02-28"), item(null), item("2024-03-01", 130))
        val filters = AdvancedSearchFilters(
            maxDurationMinutes = 2, publishedFrom = "2024-03-01", publishedTo = "2024-02-29",
        )
        assertEquals(listOf(items[0]), VideoSiteFilters.applyLocalFilters(items, filters))
        assertEquals(items.take(3), VideoSiteFilters.applyLocalFilters(items, filters, filterDateRange = false))
        assertEquals(listOf(items[0], items[3]), VideoSiteFilters.applyLocalFilters(items, filters, filterDuration = false))
    }
}
