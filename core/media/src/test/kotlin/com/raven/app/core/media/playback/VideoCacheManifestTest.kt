package com.raven.app.core.media.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoCacheManifestTest {
    private val selected = "site:media:1080p"
    private val playlist = "https://fixture.invalid/master.m3u8"
    private val playlistKey = "$selected|hls|$playlist"
    private val segmentKey = "$selected|hls|https://fixture.invalid/media.ts"

    @Test fun `every entry belongs to the selected download`() {
        val primary = entry(selected, 0L, 8L)
        val other = entry("site:other:1080p", 0L, 4L)
        assertNull(VideoCacheManifest(listOf(primary, other)).validate(selected, 12L))
        assertNull(VideoCacheManifest(listOf(other)).validate(selected, 4L))
        assertNull(VideoCacheManifest(listOf(primary, primary)).validate(selected, 16L))
        assertNull(VideoCacheManifest(listOf(primary)).validate(selected, 9L))
    }

    @Test fun `legacy HLS can include sparse cached segments`() {
        val primary = entry(selected, 0L, 1L).copy(legacyHlsMetadata = snapshot(segmentKey))
        val entries = listOf(entry(playlistKey, 0L, 4L), entry(segmentKey, 64L, 3L), primary)
        assertEquals(primary, VideoCacheManifest(entries).validate(selected, 8L))
        assertNull(VideoCacheManifest(entries.filterNot { it.key == segmentKey }).validate(selected, 5L))
    }

    @Test fun `each HLS snapshot must reference ranges from the package`() {
        val primary = entry(selected, 0L, 1L).copy(
            hlsMetadata = snapshot(segmentKey),
            legacyHlsMetadata = snapshot("site:other:1080p|hls|https://fixture.invalid/media.ts"),
        )
        val entries = listOf(primary, entry(playlistKey, 0L, 4L), entry(segmentKey, 64L, 3L))
        assertNull(VideoCacheManifest(entries).validate(selected, 8L))
    }

    @Test fun `DASH retains namespaced byte ranges and older primary data without a declared length`() {
        val primary = entry(selected, 0L, 8L)
        val segment = entry("$selected|dash|https://fixture.invalid/media.mp4", 120L, 4L)
        assertEquals(primary, VideoCacheManifest(listOf(primary, segment)).validate(selected, 12L))
        assertNull(VideoCacheManifest(listOf(primary, segment.copy(spans = listOf(VideoCacheSpanRecord(Long.MAX_VALUE, 4L)))))
            .validate(selected, 12L))
        assertNull(VideoCacheManifest(listOf(primary.copy(contentLength = 9L))).validate(selected, 8L))
    }

    private fun entry(key: String, position: Long, length: Long) =
        VideoCacheEntryRecord(key, spans = listOf(VideoCacheSpanRecord(position, length)))

    private fun snapshot(part: String): String = """{"uri":"$playlist","parts":[
        {"key":"$playlistKey","position":0,"length":4},
        {"key":"$part","position":64,"length":3}
    ]}"""
}
