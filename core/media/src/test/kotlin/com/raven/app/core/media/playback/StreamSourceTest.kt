package com.raven.app.core.media.playback

import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.sameSelectionAs
import com.raven.app.core.model.sourceId
import com.raven.app.core.model.withSourceId
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class StreamSourceTest {
    private val legacy = VideoStream("1080p", "Full HD", "old")
    private val b = legacy.withSourceId("B")
    private val freshB = b.copy(url = "newB", label = "1080p").withSourceId("B")
    private val freshA = freshB.copy(url = "newA").withSourceId("A")

    @Test
    fun refreshKeepsSourceAcrossReorderingAndCaptionChanges() {
        for (list in listOf(listOf(freshA, freshB), listOf(freshB, freshA))) {
            assertEquals(freshB, StreamSelector.afterRefresh(list, b, 0))
        }
        val lowerB = VideoStream("720p", "HD", "lower").withSourceId("B")
        assertEquals(lowerB, StreamSelector.afterRefresh(listOf(freshA, lowerB), b, 0))
        assertEquals(freshA, StreamSelector.afterRefresh(listOf(freshA), b, 0))
        assertEquals(freshA, StreamSelector.afterRefresh(listOf(freshA, freshB), legacy, 0))
    }

    @Test
    fun wireFormatAndQualityStayCompatible() {
        val json = Json.encodeToString(b)
        assertEquals("B", Json.decodeFromString<VideoStream>(json).sourceId)
        assertFalse(json.contains("sourceId"))
        assertEquals(legacy.quality, b.quality)
        assertNull(legacy.sourceId)
        val auto = VideoStream("auto", "Auto", "live").withSourceId("4K")
        assertEquals(0, StreamSelector.extractHeight(auto))
        assertNull(legacy.copy(label = "线路[wrong id] · Full HD").sourceId)
        assertThrows(IllegalArgumentException::class.java) { legacy.withSourceId("bad:id") }
        assertThrows(IllegalArgumentException::class.java) { legacy.copy(quality = "").withSourceId("B") }
        assertFalse(b.sameSelectionAs(b.withSourceId("A")))
    }

    @Test
    fun cacheSeparatesSourcesButNotAddressRotations() {
        fun key(stream: VideoStream) = PlayerSourceSelection(SiteId.R34V, "item", stream, "", "").onlineCacheKey
        assertEquals("r34v:item:1080p", key(legacy))
        assertNotEquals(key(freshA), key(freshB))
        assertEquals(key(b), key(freshB))
    }
}
