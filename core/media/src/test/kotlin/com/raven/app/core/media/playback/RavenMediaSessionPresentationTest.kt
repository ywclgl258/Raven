@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import com.raven.app.core.media.R
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenMediaSessionPresentationTest {

    @Test
    fun `resolveArtworkUriTarget allows http, https, and local file URIs and rejects unsafe schemes`() {
        val https = resolveArtworkUriTarget("https://cdn.example.com/covers/work-42.jpg")
        assertEquals(
            ArtworkUriTarget.Remote("https://cdn.example.com/covers/work-42.jpg", "cdn.example.com"),
            https,
        )

        val http = resolveArtworkUriTarget("http://img.example.org/thumb.webp")
        assertEquals(
            ArtworkUriTarget.Remote("http://img.example.org/thumb.webp", "img.example.org"),
            http,
        )

        val local = resolveArtworkUriTarget("file:///storage/emulated/0/Raven/cover.png")
        assertEquals(
            ArtworkUriTarget.LocalFile("/storage/emulated/0/Raven/cover.png"),
            local,
        )

        assertTrue(resolveArtworkUriTarget("") is ArtworkUriTarget.Rejected)
        assertTrue(resolveArtworkUriTarget("   ") is ArtworkUriTarget.Rejected)
        assertTrue(resolveArtworkUriTarget("content://com.example.provider/img/1") is ArtworkUriTarget.Rejected)
        assertTrue(resolveArtworkUriTarget("data:image/png;base64,AAAA") is ArtworkUriTarget.Rejected)
        assertTrue(resolveArtworkUriTarget("javascript:alert(1)") is ArtworkUriTarget.Rejected)
        assertTrue(resolveArtworkUriTarget("https://user:pass@cdn.example.com/a.jpg") is ArtworkUriTarget.Rejected)
        assertTrue(resolveArtworkUriTarget("https:///missing-host.jpg") is ArtworkUriTarget.Rejected)
        assertTrue(resolveArtworkUriTarget("file://remote-share/cover.jpg") is ArtworkUriTarget.Rejected)
    }

    @Test
    fun `isSupportedMediaArtworkMimeType accepts standard image types including avif and rejects non-images`() {
        assertTrue(isSupportedMediaArtworkMimeType("image/jpeg"))
        assertTrue(isSupportedMediaArtworkMimeType("image/png"))
        assertTrue(isSupportedMediaArtworkMimeType("image/webp"))
        assertTrue(isSupportedMediaArtworkMimeType("image/avif"))
        assertTrue(isSupportedMediaArtworkMimeType("IMAGE/JPEG; charset=utf-8"))

        assertFalse(isSupportedMediaArtworkMimeType(""))
        assertFalse(isSupportedMediaArtworkMimeType("text/html"))
        assertFalse(isSupportedMediaArtworkMimeType("application/octet-stream"))
    }

    @Test
    fun `computeArtworkInSampleSize and scaled dimensions keep artwork bounded without OOM`() {
        assertEquals(1, computeArtworkInSampleSize(400, 300, maxDimensionPx = 512))
        assertEquals(1, computeArtworkInSampleSize(512, 512, maxDimensionPx = 512))
        assertEquals(2, computeArtworkInSampleSize(1024, 512, maxDimensionPx = 512))
        assertEquals(4, computeArtworkInSampleSize(2048, 1024, maxDimensionPx = 512))
        assertEquals(8, computeArtworkInSampleSize(4096, 4096, maxDimensionPx = 512))
        assertEquals(1, computeArtworkInSampleSize(0, 500, maxDimensionPx = 512))
        assertEquals(1, computeArtworkInSampleSize(-100, 500, maxDimensionPx = 512))

        assertEquals(320 to 240, computeScaledArtworkDimensions(320, 240, maxDimensionPx = 512))
        val (wideW, wideH) = computeScaledArtworkDimensions(3000, 300, maxDimensionPx = 512)
        assertEquals(512, wideW)
        assertTrue(wideH in 50..52)
        assertEquals(1 to 1, computeScaledArtworkDimensions(0, 0, maxDimensionPx = 512))
    }

    @Test
    fun `buildArtworkHttpRequest scopes referer to matched site and strips credential headers`() {
        val protectedSite = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = SiteId.ASMR100,
                displayName = "TestAudio",
                shortName = "TA",
                primaryKind = MediaKind.AUDIO,
                supportedKinds = setOf(MediaKind.AUDIO),
                defaultHost = "audio.example",
                networkProfile = SiteNetworkProfile(
                    userAgent = "RavenAudioTestUA/1.0",
                    referer = "https://audio.example/",
                    mediaReferer = "https://media-ref.audio.example/",
                    mediaDomains = setOf("img.audio.example"),
                ),
            )
            override val mediaTransportHook = object : MediaTransportHook {
                override fun extraMediaHeaders(url: String): Map<String, String> = mapOf(
                    "Origin" to "https://audio.example",
                    "Cookie" to "session=secret",
                    "Authorization" to "Bearer secret-token",
                    "X-Auth-Token" to "leak-me-not",
                )
            }
        }
        val registry = SiteRegistry(listOf(protectedSite))

        val matchedReq = buildArtworkHttpRequest(
            url = "https://img.audio.example/cover/123.jpg",
            host = "img.audio.example",
            siteRegistry = registry,
        )
        assertEquals("https://media-ref.audio.example/", matchedReq.header("Referer"))
        assertEquals("RavenAudioTestUA/1.0", matchedReq.header("User-Agent"))
        assertEquals("https://audio.example", matchedReq.header("Origin"))
        assertNull(matchedReq.header("Cookie"))
        assertNull(matchedReq.header("Authorization"))
        assertNull(matchedReq.header("X-Auth-Token"))
        assertEquals(SiteId.ASMR100, matchedReq.tag(SiteRequestTag::class.java)?.siteId)

        val foreignReq = buildArtworkHttpRequest(
            url = "https://unrelated.cdn.test/banner.png",
            host = "unrelated.cdn.test",
            siteRegistry = registry,
        )
        assertNull(foreignReq.header("Referer"))
        assertNull(foreignReq.header("Origin"))
        assertNull(foreignReq.header("Cookie"))
        assertNull(foreignReq.header("Authorization"))
        assertNull(foreignReq.tag(SiteRequestTag::class.java))
        assertEquals(SiteNetworkProfile.DEFAULT_MOBILE_UA, foreignReq.header("User-Agent"))
    }

    @Test
    fun `bounded artwork LRU cache evicts eldest entries by count and byte budget`() {
        val cache = BoundedArtworkLruCache<String, ByteArray>(
            maxEntries = 3,
            maxBytes = 100,
            sizeOf = { it.size },
        )
        cache.put("a", ByteArray(40))
        cache.put("b", ByteArray(40))
        assertEquals(80, cache.currentBytes())

        // Touch "a" so "b" becomes least recently used.
        assertNotNull(cache.get("a"))
        cache.put("c", ByteArray(40))
        assertNull(cache.get("b"))
        assertNotNull(cache.get("a"))
        assertNotNull(cache.get("c"))
        assertEquals(80, cache.currentBytes())

        // Entry larger than total byte budget is skipped without clearing existing entries.
        cache.put("oversized", ByteArray(150))
        assertNull(cache.get("oversized"))
        assertEquals(2, cache.size())

        cache.clear()
        assertEquals(0, cache.size())
        assertEquals(0, cache.currentBytes())
    }

    @Test
    fun `media session seek button specs map audio and video increments accurately`() {
        val audioButtons = buildAudioMediaButtonSpecs()
        assertEquals(2, audioButtons.size)
        assertEquals(CommandButton.ICON_SKIP_BACK_15, audioButtons[0].icon)
        assertEquals(Player.COMMAND_SEEK_BACK, audioButtons[0].playerCommand)
        assertEquals(CommandButton.ICON_SKIP_FORWARD_15, audioButtons[1].icon)
        assertEquals(Player.COMMAND_SEEK_FORWARD, audioButtons[1].playerCommand)

        val audioButtons30 = buildAudioMediaButtonSpecs(30_000L)
        assertEquals(CommandButton.ICON_SKIP_BACK_30, audioButtons30[0].icon)
        assertEquals(CommandButton.ICON_SKIP_FORWARD_30, audioButtons30[1].icon)

        val videoButtons = buildVideoMediaButtonSpecs()
        assertEquals(2, videoButtons.size)
        assertEquals(CommandButton.ICON_SKIP_BACK_5, videoButtons[0].icon)
        assertEquals(CommandButton.ICON_SKIP_FORWARD_15, videoButtons[1].icon)

        assertEquals(CommandButton.ICON_SKIP_FORWARD_15, resolveSeekButtonIcon(15_000L, forward = true))
        assertEquals(CommandButton.ICON_SKIP_BACK_15, resolveSeekButtonIcon(15_000L, forward = false))
        assertEquals(CommandButton.ICON_SKIP_FORWARD, resolveSeekButtonIcon(20_000L, forward = true))
        assertEquals(CommandButton.ICON_SKIP_BACK, resolveSeekButtonIcon(20_000L, forward = false))
    }

    @Test
    fun `resolveMediaSessionPresentation strips title, artist, and artwork URI when redacted`() {
        val redacted = resolveMediaSessionPresentation(
            title = "Secret Track 01",
            artist = "Private Circle",
            artworkUrl = "https://img.audio.example/secret-cover.jpg",
            privatePlaceholderTitle = "Playing media",
            redacted = true,
        )
        assertTrue(redacted.isRedacted)
        assertEquals("Playing media", redacted.title)
        assertNull(redacted.artist)
        assertNull(redacted.artworkUriString)

        val visible = resolveMediaSessionPresentation(
            title = "Track 01",
            artist = "Work Title",
            artworkUrl = "https://img.audio.example/cover.jpg",
            privatePlaceholderTitle = "Playing media",
            redacted = false,
        )
        assertFalse(visible.isRedacted)
        assertEquals("Track 01", visible.title)
        assertEquals("Work Title", visible.artist)
        assertEquals("https://img.audio.example/cover.jpg", visible.artworkUriString)

        val unsafeArtwork = resolveMediaSessionPresentation(
            title = "Track 02",
            artist = "",
            artworkUrl = "data:image/png;base64,AAAA",
            privatePlaceholderTitle = "Playing media",
            redacted = false,
        )
        assertNull(unsafeArtwork.artist)
        assertNull(unsafeArtwork.artworkUriString)
    }

    @Test
    fun `audio direct-open extra, disguise redaction, and video notification icon follow contract`() {
        assertEquals(
            "com.raven.app.extra.OPEN_ACTIVE_AUDIO_WORK",
            AudioPlaybackController.EXTRA_OPEN_ACTIVE_AUDIO_WORK,
        )
        assertTrue(
            shouldRedactAudioNotification(
                appLockEnabled = false,
                incognitoMode = false,
                privacyScreenSecure = false,
                safeCoverMode = false,
                mediaHiddenByPrivateLibrary = false,
                launcherDisguised = true,
            ),
        )
        assertNotEquals(0, R.drawable.ic_raven_notification_video)
        assertNotEquals(android.R.drawable.ic_media_play, R.drawable.ic_raven_notification_video)
    }
}
