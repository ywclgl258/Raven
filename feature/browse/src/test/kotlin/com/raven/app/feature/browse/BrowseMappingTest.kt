package com.raven.app.feature.browse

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
