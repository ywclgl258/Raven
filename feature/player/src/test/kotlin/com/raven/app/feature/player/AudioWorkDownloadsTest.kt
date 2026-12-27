package com.raven.app.feature.player

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.VideoStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioWorkDownloadsTest {
    private val site = SiteDescriptor(
        id = SiteId.ASMR100,
        displayName = "Audio",
        primaryKind = MediaKind.AUDIO,
        defaultHost = "audio.example.org",
        networkProfile = SiteNetworkProfile(mediaDomains = setOf("media.example.org")),
    )
    private val native = VideoStream(
        quality = "FLAC",
        label = "Disc 1/Opening",
        url = "https://media.example.org/download/23?signature=old",
        mimeTypeHint = "audio/flac",
        isSiteDownload = true,
    )

    @Test
    fun `native option uses the original audio format and a safe document name`() {
        val track = requireNotNull(audioDownloadTrack(native, site))
        assertEquals("Disc 1_Opening.flac", track.fileName("Work"))
        assertEquals("audio/flac", track.mimeType)
        assertNull(audioDownloadTrack(native.copy(isSiteDownload = false), site))
        assertNull(audioDownloadTrack(native.copy(url = "https://media.example.org.other.org/download/23"), site))
        assertNull(audioDownloadTrack(native.copy(url = "http://media.example.org/download/23"), site))
        assertNull(audioDownloadTrack(native.copy(mimeTypeHint = "video/mp4"), site))
    }

    @Test
    fun `library avoids collisions for identical and sanitized track names without reordering`() {
        val labels = listOf("Disc/Opening", "Disc/Opening", "disc_Opening", "Ending")
        val tracks = labels.mapIndexed { i, label ->
            val stream = native.copy(label = label, url = "https://media.example.org/download/$i")
            requireNotNull(audioDownloadTrack(stream, site))
        }
        val units = audioLibraryUnits(tracks, "Work")
        assertEquals(labels, units.map { it.label })
        assertEquals(tracks.map { it.stream.url }, units.map { it.url })
        assertEquals(4, units.distinctBy { it.fileName.lowercase() }.size)
        assertEquals("Ending.flac", units.last().fileName)
        assertEquals(units.reversed(), audioLibraryUnits(tracks.reversed(), "Work"))
    }

    @Test
    fun `signed link refresh preserves the selected track and audio format`() {
        val selected = requireNotNull(audioDownloadTrack(native, site))
        val renewed = native.copy(url = "https://audio.example.org/download/23?signature=new")
        val wrongTrack = native.copy(url = "https://media.example.org/download/24?signature=new")
        val wrongFormat = renewed.copy(quality = "MP3", mimeTypeHint = "audio/mpeg")
        val freshTracks = listOf(wrongTrack, wrongFormat, renewed).mapNotNull { audioDownloadTrack(it, site) }

        assertEquals(renewed.url, matchAudioDownload(selected, freshTracks)?.stream?.url)
        assertNull(matchAudioDownload(selected, freshTracks.take(2)))
        val ambiguous = renewed.copy(url = "https://audio.example.org/download/23?signature=other")
        assertNull(matchAudioDownload(selected, freshTracks + requireNotNull(audioDownloadTrack(ambiguous, site))))
    }

    @Test
    fun `audio redirect accepts relative paths and rejects origin changes`() {
        val origin = native.url.toHttpUrl()
        assertEquals(
            "https://media.example.org/files/23.flac",
            resolveAudioRedirect(origin, "/files/23.flac")?.toString(),
        )
        assertNull(resolveAudioRedirect(origin, "https://audio.example.org/files/23.flac"))
        assertNull(resolveAudioRedirect(origin, "http://media.example.org/files/23.flac"))
        assertNull(resolveAudioRedirect(origin, "https://media.example.org:8443/files/23.flac"))
        assertNull(resolveAudioRedirect(origin, "https://name@media.example.org/files/23.flac"))
    }

    @Test
    fun `audio saves reject playlist and sign in response types`() {
        assertTrue(isAudioFileResponse("audio/flac"))
        assertTrue(isAudioFileResponse("application/octet-stream"))
        assertFalse(isAudioFileResponse("text/html; charset=UTF-8"))
        assertFalse(isAudioFileResponse("audio/x-mpegurl"))
        assertFalse(isAudioFileResponse("video/mp4"))
    }

    @Test
    fun `multi chunk transfer copies every byte and reports progress`() {
        val bytes = ByteArray(160_000) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()

        copyAudioBytes(bytes.size.toLong(), ByteArrayInputStream(bytes)::read, output, {}, { progress.add(it) })

        assertArrayEquals(bytes, output.toByteArray())
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())
        assertTrue(progress.zipWithNext().all { (before, after) -> before < after })
    }

    @Test
    fun `transfer fails if the audio ends before the declared length`() {
        val input = ByteArrayInputStream(byteArrayOf(1, 2, 3))
        assertThrows(IOException::class.java) {
            copyAudioBytes(4L, input::read, ByteArrayOutputStream(), {}, {})
        }
    }

    @Test
    fun `cancelled transfer never writes the chunk that just returned`() {
        val output = ByteArrayOutputStream()
        var cancelled = false
        assertThrows(CancellationException::class.java) {
            copyAudioBytes(
                totalBytes = 2L,
                read = { buffer, offset, _ ->
                    buffer[offset] = 1
                    cancelled = true
                    1
                },
                output = output,
                ensureActive = { if (cancelled) throw CancellationException() },
                onProgress = {},
            )
        }
        assertEquals(0, output.size())
    }
}
