package com.raven.app.core.media.playback

import com.raven.app.core.common.RustParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AudioLyricTimelineTest {
    @Test
    fun repeatedTranslationsGapsAndBackwardSeeks() {
        val doc = "[ar:artist]\r\n[0:08.0][00:03.00]歌词\r[0:03:000]歌詞\n[00:05]\n[OFFSET:+200]"
        val expected = listOf(
            AudioLyricLine(2800, 4800, "歌词\n歌詞"),
            AudioLyricLine(4800, 7800, ""),
            AudioLyricLine(7800, 12800, "歌词"),
        )
        assertEquals(expected, kotlinLyricLines(doc))
        if (RustParsers.available) assertEquals(expected, rustLyricLines(doc))
        assertEquals(listOf(expected.first(), expected.last()), parseAudioSubtitleLines("lrc", "\uFEFF$doc"))
        val caption = parseAudioSubtitle("lrc", "\uFEFF$doc")
        assertEquals("歌词", caption(20_000))
        assertEquals("", caption(2799))
        assertEquals("歌词\n歌詞", caption(2800))
        assertEquals("", caption(4800))
        assertEquals("歌词", caption(7800))
    }

    @Test
    fun offsetFractionsRepeatedLabelsAndMalformedTags() {
        val doc = "[0:00.1]early\n[0:02:45][0:03:45]chorus\n[0:04.000][0:60]literal\n[offset:200]"
        val expected = listOf(
            AudioLyricLine(-100, 2250, "early"),
            AudioLyricLine(2250, 3250, "chorus"),
            AudioLyricLine(3250, 3800, "chorus"),
            AudioLyricLine(3800, 8800, "[0:60]literal"),
        )
        assertEquals(expected, kotlinLyricLines(doc))
        if (RustParsers.available) assertEquals(expected, rustLyricLines(doc))
        assertEquals(expected, parseAudioSubtitleLines("lrc", doc))
    }

    @Test
    fun invalidDocumentsStillReportValidationErrors() {
        for (doc in listOf("[01:60]bad", "[01:01]   \n[01:02]", "[0:01]test\n".repeat(25_001))) {
            assertThrows(IllegalArgumentException::class.java) { parseAudioSubtitle("lrc", doc) }
        }
    }
}
