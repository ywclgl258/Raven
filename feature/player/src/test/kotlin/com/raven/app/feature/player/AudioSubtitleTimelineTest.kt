package com.raven.app.feature.player

import com.raven.app.core.media.playback.parseAudioSubtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class AudioSubtitleTimelineTest {
    @Test
    fun webVttSupportsBomMultilineCuesGapsAndBackwardSeek() {
        val caption = parseAudioSubtitle("vtt", "\uFEFF" + """
            WEBVTT

            00:00:01.000 --> 00:00:03.000
            晚安
            <i>おやすみ</i>

            00:00:05.500 --> 00:00:06.000
            下一句
        """.trimIndent().replace("\n", "\r\n"))
        assertEquals("", caption(999))
        assertEquals("下一句", caption(5_500))
        assertEquals("晚安\nおやすみ", caption(1_000))
        assertEquals("", caption(3_000))
        assertEquals("", caption(6_000))
    }

    @Test
    fun readsSubRipAndStyledAssText() {
        val srt = parseAudioSubtitle("srt", "1\n00:00:01,100 --> 00:00:02,700\n第一句\n")
        assertEquals("第一句", srt(1_100))
        assertEquals("", srt(2_700))

        val ass = parseAudioSubtitle("ass", """
            [Script Info]
            ScriptType: v4.00+
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.35,0:00:03.00,Default,,0,0,0,,第一行\N第二行
        """.trimIndent())
        assertEquals("", ass(1_349))
        assertEquals("第一行\n第二行", ass(1_350))
        assertEquals("", ass(3_000))
    }

    @Test
    fun lrcRespectsOffsetRepeatedTimesTranslationsAndEmptyMarkers() {
        val lyrics = parseAudioSubtitle("lrc", """
            [ar:test]
            [00:03.00][00:08.0]再次相遇
            [00:03.000]また会った
            [00:05]
            [offset:+200]
        """.trimIndent())
        assertEquals("", lyrics(2_799))
        assertEquals("再次相遇\nまた会った", lyrics(2_800))
        assertEquals("", lyrics(4_800))
        assertEquals("再次相遇", lyrics(7_800))
    }

    @Test
    fun invalidDocumentsReportFailure() {
        assertThrows(IllegalArgumentException::class.java) { parseAudioSubtitle("lrc", "no timestamps") }
        assertThrows(IllegalArgumentException::class.java) { parseAudioSubtitle("vtt", "WEBVTT\n\n") }
    }
}
