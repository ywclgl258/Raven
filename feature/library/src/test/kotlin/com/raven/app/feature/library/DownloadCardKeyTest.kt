package com.raven.app.feature.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadCardKeyTest {
    @Test
    fun `resolver keeps every colon inside an item id`() {
        val key = DownloadCardKey(sectionKey = "NONE:all", itemId = "iwara:series-1:chapter-2:720p")
        assertEquals("iwara:series-1:chapter-2:720p", downloadIdForCardKey(key))
        assertNull(downloadIdForCardKey("dl_item:NONE:all:legacy"))
    }
}
