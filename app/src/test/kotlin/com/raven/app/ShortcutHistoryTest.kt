package com.raven.app

import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutHistoryTest {
    private val registry = SiteRegistry(emptyList())
    private val site = SiteId.of("fixture")
    private val watch = WatchProgress(
        site, "work", "/work", "Work", positionMs = 38_000, durationMs = 180_000, updatedAt = 9,
    )

    @Test
    fun savedTrackResumesAudioWithItsPositionEvenWhenSitePluginIsUnavailable() {
        val audio = watch.copy(quality = "track:2")
        assertEquals(ShortcutHistoryTarget.Audio(audio), selectShortcutHistory(listOf(audio), emptyList(), registry))
        val video = watch.copy(quality = "track:2x")
        assertEquals(ShortcutHistoryTarget.Video(video), selectShortcutHistory(listOf(video), emptyList(), registry))
    }

    @Test
    fun newerReadingProgressWinsAndCompletedPlaybackIsSkipped() {
        val reading = ReadingProgress(site, "book", "/book", "Book", currentPage = 3, totalPages = 10, updatedAt = 10)
        assertEquals(ShortcutHistoryTarget.Gallery(reading), selectShortcutHistory(listOf(watch), listOf(reading), registry))
        assertNull(selectShortcutHistory(listOf(watch.copy(completed = true)), emptyList(), registry))
    }
}
