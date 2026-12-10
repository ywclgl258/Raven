package com.raven.app.core.database

import com.raven.app.core.database.domain.FeedExposureFilter
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedExposureFilterTest {
    private val site = SiteId.R34V
    private val other = SiteId.NHENTAI

    @Test
    fun `already exposed works are removed from the batch`() {
        val kept = item(site, "kept")
        val seen = item(site, "seen")

        val result = FeedExposureFilter.filter(listOf(kept, seen), setOf("r34v:seen"))

        assertEquals(listOf(kept), result)
    }

    @Test
    fun `an exhausted feed falls back to the unfiltered batch`() {
        val candidates = listOf(item(site, "a"), item(other, "b"))

        val result = FeedExposureFilter.filter(candidates, setOf("r34v:a", "nhentai:b"))

        assertEquals(candidates, result)
    }

    @Test
    fun `an empty exposure set keeps the batch untouched`() {
        val candidates = listOf(item(site, "a"))

        assertEquals(candidates, FeedExposureFilter.filter(candidates, emptySet()))
    }

    @Test
    fun `blocked works are removed even when every candidate is excluded`() {
        val blocked = item(site, "blocked")
        val other = item(other, "other")

        val result = FeedExposureFilter.filter(
            candidates = listOf(blocked, other),
            excludedKeys = setOf("r34v:blocked", "nhentai:other"),
            blockedKeys = setOf("r34v:blocked"),
        )

        assertEquals(listOf(other), result)
    }

    @Test
    fun `a blocked work is never restored by the exhaustion fallback`() {
        val blocked = item(site, "blocked")

        val result = FeedExposureFilter.filter(
            candidates = listOf(blocked),
            excludedKeys = setOf("r34v:blocked"),
            blockedKeys = setOf("r34v:blocked"),
        )

        assertEquals(emptyList<MediaItem>(), result)
    }

    private fun item(siteId: SiteId, id: String) = MediaItem(
        siteId = siteId,
        id = id,
        url = "https://example.com/" + id,
        kind = MediaKind.VIDEO,
        title = id,
    )
}