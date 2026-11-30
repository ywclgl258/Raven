package com.raven.app.core.sitespi

import java.awt.image.BufferedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebVttSpriteParserTest {
    @Test
    fun `timestamp lookup respects cue boundaries and gaps`() {
        val timeline = fixtureTimeline()

        assertEquals(5, timeline.cues.size)
        assertNull(timeline.cueAt(-1L))
        assertEquals("sprites.png", timeline.cueAt(0L)?.spriteUrl)
        assertEquals(0, timeline.cueAt(5_499L)?.rect?.x)
        assertEquals("./sprites.png", timeline.cueAt(5_500L)?.spriteUrl)
        assertEquals(2, timeline.cueAt(9_999L)?.rect?.x)
        assertNull(timeline.cueAt(10_000L))
        assertNull(timeline.cueAt(12_500L))
        assertEquals("../sprites.png?size=small", timeline.cueAt(3_723_004L)?.spriteUrl)
        assertNull(timeline.cueAt(3_725_000L))
    }

    @Test
    fun `overlapping cues prefer latest active cue`() {
        val timeline = fixtureTimeline()

        assertEquals(30_000L, timeline.cueAt(31_000L)?.startMs)
        assertEquals(32_000L, timeline.cueAt(32_500L)?.startMs)
        assertEquals(30_000L, timeline.cueAt(33_000L)?.startMs)
        assertNull(timeline.cueAt(35_000L))
    }

    @Test
    fun `cue rectangles select the expected tile from a local sprite`() {
        val sprite = BufferedImage(4, 2, BufferedImage.TYPE_INT_ARGB)
        val leftColor = 0xFF12AB34.toInt()
        val rightColor = 0xFFCD5612.toInt()
        sprite.setRGB(0, 0, 4, 2, intArrayOf(
            leftColor, leftColor, rightColor, rightColor,
            leftColor, leftColor, rightColor, rightColor,
        ), 0, 4)
        val timeline = fixtureTimeline()

        for ((position, expectedColor) in listOf(0L to leftColor, 6_000L to rightColor)) {
            val rect = requireNotNull(timeline.cueAt(position)).rect
            assertTrue(rect.fitsWithin(sprite.width, sprite.height))
            val tile = sprite.getSubimage(rect.x, rect.y, rect.width, rect.height)
            assertEquals(2, tile.width)
            assertEquals(2, tile.height)
            assertEquals(expectedColor, tile.getRGB(0, 0))
            assertEquals(expectedColor, tile.getRGB(1, 1))
        }
        val tooWide = WebVttSpriteParser.SpriteRect(2, 0, Int.MAX_VALUE, 2)
        assertFalse(tooWide.fitsWithin(sprite.width, sprite.height))
    }

    @Test
    fun `content without a WebVTT header has no cues`() {
        assertTrue(WebVttSpriteParser.parse("00:00.000 --> 00:10.000\nsprites.png#xywh=0,0,2,2").cues.isEmpty())
    }

    private fun fixtureTimeline(): WebVttSpriteParser.Timeline {
        val fixture = requireNotNull(javaClass.getResourceAsStream("/seek-preview/sprites.vtt"))
        val text = fixture.bufferedReader().use { it.readText() }
            .replace("\r\n", "\n")
            .replace("\n", "\r\n")
        return WebVttSpriteParser.parse("\uFEFF$text")
    }
}
