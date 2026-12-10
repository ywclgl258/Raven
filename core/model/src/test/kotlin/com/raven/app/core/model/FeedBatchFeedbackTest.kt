package com.raven.app.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedBatchFeedbackTest {
    private val site = SiteId.R34V

    @Test
    fun `an exposed work that was never opened is reported as skipped`() {
        val tracker = FeedBatchFeedback()
        val item = item("a")

        tracker.onExposed(item)

        assertEquals(listOf(item), tracker.drainSkipped())
    }

    @Test
    fun `an opened work is not reported as skipped`() {
        val tracker = FeedBatchFeedback()
        val item = item("a")

        tracker.onExposed(item)
        tracker.onOpened(item)

        assertEquals(emptyList<MediaItem>(), tracker.drainSkipped())
    }

    @Test
    fun `an explicitly dismissed work is not reported as skipped`() {
        val tracker = FeedBatchFeedback()
        val item = item("a")

        tracker.onExposed(item)
        tracker.onDismissed(item)

        assertEquals(emptyList<MediaItem>(), tracker.drainSkipped())
    }

    @Test
    fun `draining resets the tracker so each batch reports its own skips`() {
        val tracker = FeedBatchFeedback()
        tracker.onExposed(item("a"))

        assertEquals(1, tracker.drainSkipped().size)
        assertEquals(emptyList<MediaItem>(), tracker.drainSkipped())

        tracker.onExposed(item("b"))
        assertEquals(listOf("r34v:b"), tracker.drainSkipped().map { it.compositeKey })
    }

    private fun item(id: String) = MediaItem(
        siteId = site,
        id = id,
        url = "https://example.com/" + id,
        kind = MediaKind.VIDEO,
        title = id,
    )
}