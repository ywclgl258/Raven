package com.raven.app.feature.browse

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseMappingTest {
    @Test
    fun batchSearchDatesAndMetricSortsPreserveTiesAndUnknownValues() {
        val a = sampleMediaItem(SiteId.R34V, "a", MediaKind.VIDEO)
            .copy(dateLabel = "2024年2月29日", views = 10, likes = 3, rating = 2.0f)
        val b = a.copy(id = "b", dateLabel = "1 Mar 2024", likes = 2, rating = 4.5f)
        val c = b.copy(id = "c", dateLabel = "2023-02-29", views = null, likes = null, rating = null)
        val items = listOf(c, b, a)
        val bounds = AdvancedSearchFilters(publishedFrom = "2024-03-01", publishedTo = "2024-02-29")
        assertEquals(listOf(b, a), items.filterSearchDates(bounds))
        assertEquals(listOf(b, a, c), sortMediaItemsClientSide(items, FeedSort.VIEWS_WEEK))
        assertEquals(listOf(a, b, c), sortMediaItemsClientSide(items, FeedSort.LIKES))
        assertEquals(listOf(a, b, c), sortMediaItemsClientSide(items, FeedSort.POPULAR))
        assertEquals(listOf(b, a, c), sortMediaItemsClientSide(items, FeedSort.RATING))
    }

    @Test
    fun `labels cover all options and views wording matches media`() {
        assertTrue(FeedSort.entries.all { it.displayLabel().isNotBlank() })
        assertTrue(MediaKind.entries.all { it.displayLabel().isNotBlank() })
        assertTrue(ReaderMode.entries.all { it.displayLabel().isNotBlank() })
        assertTrue(SearchScope.entries.all { it.displayLabel().isNotBlank() })
        assertEquals("最多浏览", FeedSort.VIEWS.displayLabel(MediaKind.COMIC))
        assertEquals("最多播放", FeedSort.VIEWS.displayLabel(MediaKind.VIDEO))
    }

    @Test
    fun `date sort leaves unknown dates last and preserves direction specific ties`() {
        fun item(id: String, date: String?) =
            sampleMediaItem(SiteId.R34V, id, MediaKind.VIDEO).copy(dateLabel = date)

        val items = listOf(item("a", "2024-05-01"), item("missing", null), item("b", "2024-05-01"), item("older", "2023-05-01"))
        assertEquals(listOf("a", "b", "older", "missing"), sortMediaItemsClientSide(items, FeedSort.NEWEST).map { it.id })
        assertEquals(listOf("older", "b", "a", "missing"), sortMediaItemsClientSide(items, FeedSort.OLDEST).map { it.id })
    }
}
