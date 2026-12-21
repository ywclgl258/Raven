package com.raven.app.sites.audio

import com.raven.app.core.common.RustParsers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Asmr100TrackSubtitlesTest {
    @Test
    fun nativeTreeMatchesCompleteStreamAndDownloadMetadata() {
        val json = """
            [{"type":"folder","title":"MP3","children":[
              {"type":"audio","title":"Part.mp3","mediaStreamUrl":"https://example.org/listen?q=x",
               "mediaDownloadUrl":"https://example.org/1.mp3","size":700,"duration":32.5},
              {"type":"text","title":"Part.mp3.vtt","mediaStreamUrl":"https://example.org/caption"},
              {"type":"other","title":"Part.srt","mediaDownloadUrl":"https://example.org/second"}]},
             {"type":"folder","title":"WAV","children":[
              {"type":"audio","title":"Part.wav","mediaStreamUrl":"https://example.org/stream.wav",
               "mediaDownloadUrl":"https://example.org/download.wav"},
              {"type":"subtitle","title":"Part.wav.zh-CN.lrc","mediaStreamUrl":"file:///bad",
               "mediaDownloadUrl":"https://example.org/lrc"}]},
             {"type":"audio","title":"Another","mediaStreamUrl":"https://example.org/audio.aac#start",
              "mediaDownloadUrl":"https://example.org/download.opus","duration":"3605.4"},
             {"type":"audio","title":"Invalid","mediaStreamUrl":"file:///bad"},
             {"type":"other","title":"Extras.pdf"},{"type":"image"}]
        """.trimIndent()
        val result = nativeTrackTree(json)
        if (!RustParsers.available) {
            assertNull(result)
            return
        }
        val nodes = (Json.parseToJsonElement(json) as JsonArray).filterIsInstance<JsonObject>()
        assertEquals(Asmr100Tracks(Asmr100TrackParser.parseTrackTree(nodes), false), result)
        assertEquals(true, nativeTrackTree("""{"type":"image"}""")?.imageOnly)
        assertEquals(false, nativeTrackTree("""[{"type":"image"},{"type":"folder"}]""")?.imageOnly)
        assertNull(nativeTrackTree("bad json"))
    }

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
