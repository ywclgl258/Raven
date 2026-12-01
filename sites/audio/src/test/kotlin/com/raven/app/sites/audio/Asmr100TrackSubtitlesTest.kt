package com.raven.app.sites.audio

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Asmr100TrackSubtitlesTest {
    @Test
    fun encodingSpecificCaptionsFollowTheSelectedStreamingAndDownloadTrack() {
        val summary = Asmr100TrackParser.parseTrackTree(
            listOf(
                folder("MP3", file("audio", "Track 01.mp3", "1"), file("text", "Track 01.mp3.vtt", "2")),
                folder("WAV", file("audio", "Track 01.wav", "3"), file("text", "Track 01.wav.vtt", "4")),
            ),
        )
        val stream = summary.streams.single().subtitles.single()
        assertEquals(mediaUrl("2"), stream.url)
        assertEquals("Track 01.mp3.vtt", stream.title)
        assertEquals("vtt", stream.format)
        assertEquals(mediaUrl("4"), summary.downloadStreams.single().subtitles.single().url)
        assertEquals(2, summary.subtitleCount)
    }

    @Test
    fun separateCaptionFolderMatchesOnlyWhenTheTrackNameIsUnambiguous() {
        val summary = Asmr100TrackParser.parseTrackTree(
            listOf(
                folder("Disc A", file("audio", "Intro.mp3", "a"), file("audio", "Final.wav", "b")),
                folder("Disc B", file("audio", "Intro.mp3", "c"), file("other", "INTRO.srt", "d")),
                folder("字幕", file("text", "Final.wav.zh-CN.lrc", "e"), file("text", "Intro.vtt", "f")),
            ),
        )
        val tracks = summary.streams.associateBy { it.url }
        assertTrue(tracks.getValue(mediaUrl("a")).subtitles.isEmpty())
        assertEquals("lrc", tracks.getValue(mediaUrl("b")).subtitles.single().format)
        assertEquals(mediaUrl("d"), tracks.getValue(mediaUrl("c")).subtitles.single().url)
    }

    @Test
    fun captionFallsBackToHttpsDownloadAndRejectsNonMediaDocuments() {
        val summary = Asmr100TrackParser.parseTrackTree(
            listOf(
                file("audio", "One.mp3", "1"),
                buildJsonObject {
                    put("title", "One.ass")
                    put("type", "subtitle")
                    put("mediaStreamUrl", "file:///One.ass")
                    put("mediaDownloadUrl", mediaUrl("2"))
                },
                file("text", "One.txt", "3"),
                file("text", "One.pdf", "4"),
            ),
        )
        assertEquals(mediaUrl("2"), summary.streams.single().subtitles.single().url)
        assertEquals(2, summary.scriptCount)
        assertEquals(1, summary.subtitleCount)
    }

    private fun file(type: String, title: String, id: String) = buildJsonObject {
        put("type", type)
        put("title", title)
        put("mediaStreamUrl", mediaUrl(id))
    }

    private fun folder(title: String, vararg children: JsonObject) = buildJsonObject {
        put("type", "folder")
        put("title", title)
        put("children", JsonArray(children.toList()))
    }

    private fun mediaUrl(id: String) = "https://media.example.org/api/media/stream/$id"
}
