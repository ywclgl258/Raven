@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.CuesWithTiming
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.UnwrappedMedia
import com.raven.app.core.network.RavenHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackCoreTest {
    // ---- LinkSpeedEstimator ----

    @Test
    fun `link speed estimator invalidates on routeEpoch change and respects TTL and sample precedence`() {
        var epoch = 1L
        var now = 10_000L
        val estimator = LinkSpeedEstimator(
            context = null,
            routeEpochProvider = { epoch },
            clockMs = { now },
        )

        assertFalse(estimator.isKnown())
        // Stale epoch seed rejected
        assertFalse(estimator.seed(3_000, measuredOnEpoch = 0L))
        // Current epoch seed accepted
        assertTrue(estimator.seed(3_000, measuredOnEpoch = 1L))
        assertEquals(3_000, estimator.estimateKbps())

        // Sub-16KiB transfer ignored
        assertFalse(estimator.recordSample(bytes = 4_096L, elapsedMs = 10L, measuredOnEpoch = 1L))
        assertEquals(3_000, estimator.estimateKbps())

        // Valid transfer sample (100_000 bytes in 100 ms = 8_000 kbps) overrides seed
        assertTrue(estimator.recordSample(bytes = 100_000L, elapsedMs = 100L, measuredOnEpoch = 1L))
        assertEquals(8_000, estimator.estimateKbps())

        // Route epoch change immediately wipes estimates
        epoch = 2L
        assertEquals(0, estimator.estimateKbps())
        assertFalse(estimator.isKnown())

        // 5-minute TTL expiration
        assertTrue(estimator.seed(4_500, measuredOnEpoch = 2L))
        assertEquals(4_500, estimator.estimateKbps())
        now += LinkSpeedEstimator.ESTIMATE_TTL_MS + 1L
        assertEquals(0, estimator.estimateKbps())
    }

    @Test
    fun `local subtitle timeline applies both offset directions and preserves overlaps`() {
        val first = Cue.Builder().setText("first").build()
        val second = Cue.Builder().setText("second").build()
        val timeline = PlayerExternalSubtitle(
            label = "captions.srt",
            samples = listOf(
                CuesWithTiming(listOf(second), 1_500_000L, 1_000_000L),
                CuesWithTiming(listOf(first), 1_000_000L, 1_000_000L),
            ),
        )

        assertTrue(timeline.cuesAt(positionMs = 1_199L, offsetMs = 200).isEmpty())
        assertEquals(listOf(first), timeline.cuesAt(positionMs = 1_200L, offsetMs = 200))
        assertEquals(listOf(first, second), timeline.cuesAt(positionMs = 1_300L, offsetMs = -200))
        assertEquals(listOf(second), timeline.cuesAt(positionMs = 1_800L, offsetMs = -200))
        assertEquals(500L, timeline.timeToNextCueChangeMs(positionMs = 1_800L, offsetMs = -200))
        assertNull(timeline.timeToNextCueChangeMs(positionMs = 2_700L, offsetMs = 200))
    }

    @Test
    fun savedLoopRequiresSeekableMediaAndFitsKnownDuration() {
        val range = VideoLoopRange(1_000, 2_000)
        assertFalse(range.canPlay(seekable = false, durationMs = 4_000))
        assertFalse(range.canPlay(seekable = true, durationMs = 1_999))
        assertFalse(VideoLoopRange.NONE.canPlay(seekable = true, durationMs = 0))
        assertTrue(range.canPlay(seekable = true, durationMs = 0))
        assertTrue(range.canPlay(seekable = true, durationMs = 2_000))
    }

    // ---- VideoLoopRange & PiP Aspect Ratio ----

    @Test
    fun `video loop range enforces 1s minimum and evaluates repeat boundaries`() {
        val pending = VideoLoopRange.NONE.withStart(10_000L)
        assertTrue(pending.hasStart)
        assertFalse(pending.isActive)

        var threw = false
        try {
            pending.withEnd(10_500L)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)

        val active = pending.withEnd(15_000L)
        assertTrue(active.isActive)
        assertTrue(active.contains(10_000L))
        assertTrue(active.contains(14_999L))
        assertFalse(active.contains(15_000L))
        assertFalse(active.shouldRepeat(14_999L, isPlaying = true))
        assertFalse(active.shouldRepeat(15_000L, isPlaying = false))
        assertTrue(active.shouldRepeat(15_000L, isPlaying = true))
        assertTrue(active.isValidFor(30_000L))
        assertFalse(active.isValidFor(12_000L))
    }

    @Test
    fun `pip aspect ratio clamps extreme aspect ratios to Android PiP bounds`() {
        assertNull(PlayerSessionController.computePipAspectRatio(0, 1080))
        val normal = PlayerSessionController.computePipAspectRatio(1920, 1080)
        assertNotNull(normal)
        assertEquals(1778, normal!!.first)
        assertEquals(1000, normal.second)

        val ultraWide = PlayerSessionController.computePipAspectRatio(4000, 1000)!!
        assertEquals(2390, ultraWide.first)

        val tallVertical = PlayerSessionController.computePipAspectRatio(500, 3000)!!
        assertEquals(419, tallVertical.first)
    }

    @Test
    fun `media transport factory resolves site and media host hooks through the registry`() {
        val siteId = SiteId.of("video-fixture")
        val url = "https://media.example.test/live"
        val manifest = "manifest".encodeToByteArray()
        val framed = byteArrayOf(1) + manifest
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = siteId,
                displayName = "Video fixture",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "video.example.test",
                networkProfile = SiteNetworkProfile(mediaDomains = setOf("media.example.test")),
            )
            override val mediaTransportHook = object : MediaTransportHook {
                override fun isHlsUrl(url: String): Boolean = url.endsWith("/live")
                override fun requiresFullResponseUnwrap(url: String): Boolean = isHlsUrl(url)
                override fun unwrapMediaBytes(url: String, bytes: ByteArray): UnwrappedMedia? =
                    if (bytes.firstOrNull() == 1.toByte()) {
                        UnwrappedMedia(bytes.copyOfRange(1, bytes.size), MimeTypes.APPLICATION_M3U8)
                    } else {
                        null
                    }
            }
        }
        val factory = MediaTransportDataSourceFactory(RavenHttpClient()) { SiteRegistry(listOf(plugin)) }

        assertEquals(MimeTypes.APPLICATION_M3U8, factory.resolveMimeTypeHint(siteId, url))
        assertEquals(MimeTypes.APPLICATION_M3U8, factory.resolveMimeTypeHint(null, url))
        assertNull(factory.resolveMimeTypeHint(null, "https://other.example.test/live"))
        val hook = factory.resolveTransportHook(null, url)
        assertTrue(hook.requiresFullResponseUnwrap(url))
        assertEquals(UnwrappedMedia(manifest, MimeTypes.APPLICATION_M3U8), hook.unwrapMediaBytes(url, framed))
    }

    @Test
    fun `existing unwrap hooks default to buffering small known responses`() {
        val hook = object : MediaTransportHook {
            override fun requiresFullResponseUnwrap(url: String): Boolean = true
        }
        val prefix = byteArrayOf()
        assertEquals(0, hook.responseProbeBytes)
        assertTrue(hook.shouldBufferResponse(prefix, contentLength = 1024L))
        assertFalse(hook.shouldBufferResponse(prefix, contentLength = null))
        assertFalse(hook.shouldBufferResponse(prefix, contentLength = Long.MAX_VALUE))
    }

    @Test
    fun `compatible fallback prefers same-tier alternate packaging then lower tiers without cycling`() {
        val hls1440 = VideoStream("1440p", "1440p · HLS", "https://cdn.example/1440.m3u8", isHls = true)
        val mp4_1440 = VideoStream("1440p", "1440p · MP4", "https://cdn.example/1440.mp4", isHls = false)
        val hls1080 = VideoStream("1080p", "1080p · HLS", "https://cdn.example/1080.m3u8", isHls = true)
        val mp4_1080 = VideoStream("1080p", "1080p · MP4", "https://cdn.example/1080.mp4", isHls = false)
        val mp4_720 = VideoStream("720p", "720p", "https://cdn.example/720.mp4", isHls = false)
        val streams = listOf(hls1440, mp4_1440, hls1080, mp4_1080, mp4_720)

        // First fallback from 1440p HLS tries alternate 1440p MP4 first
        val step1 = PlayerSessionController.pickCompatibleFallbackStream(
            available = streams,
            current = hls1440,
            attemptedUrls = setOf(hls1440.url),
        )
        assertEquals(mp4_1440, step1)

        // Second fallback drops to highest lower tier (1080p)
        val step2 = PlayerSessionController.pickCompatibleFallbackStream(
            available = streams,
            current = mp4_1440,
            attemptedUrls = setOf(hls1440.url, mp4_1440.url),
        )
        assertEquals(hls1080, step2)

        // Exhausting all alternatives returns null (never cycles)
        assertNull(
            PlayerSessionController.pickCompatibleFallbackStream(
                available = streams,
                current = mp4_720,
                attemptedUrls = streams.map { it.url }.toSet(),
            ),
        )

        assertTrue(PlayerSessionController.isDecoderErrorCode(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertTrue(PlayerSessionController.isDecoderErrorCode(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertTrue(PlayerSessionController.isDecoderErrorCode(PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES))
        assertFalse(PlayerSessionController.isDecoderErrorCode(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
    }

    @Test
    fun `formatPlaybackErrorMessage distinguishes HTTP 429 rate limits and 403 blocks from 401 auth`() {
        fun formatPlaybackHttpStatusMessage(code: Int) =
            playbackFailurePlan(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, status = code).message(null)

        val msg429 = formatPlaybackHttpStatusMessage(429)
        assertTrue("429 should mention rate limit, got: $msg429", msg429.contains("限流"))
        assertTrue("429 should suggest switching route, got: $msg429", msg429.contains("路线") || msg429.contains("节点"))
        assertFalse("429 must not tell user they are logged out, got: $msg429", msg429.contains("登录"))

        val msg403 = formatPlaybackHttpStatusMessage(403)
        assertTrue("403 should suggest switching route, got: $msg403", msg403.contains("路线") || msg403.contains("节点"))
        assertFalse("403 must not tell user they are logged out, got: $msg403", msg403.contains("登录"))

        val msg401 = formatPlaybackHttpStatusMessage(401)
        assertTrue("401 should mention login, got: $msg401", msg401.contains("登录"))

        val msg404 = formatPlaybackHttpStatusMessage(404)
        assertFalse("404 must not tell user they are logged out, got: $msg404", msg404.contains("登录"))

        val error = PlaybackException("HTTP error", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        val fallbackBadHttp = PlayerEngineState().failurePlan(error).message(error)
        assertTrue("Fallback bad HTTP should suggest route switch, got: $fallbackBadHttp", fallbackBadHttp.contains("路线") || fallbackBadHttp.contains("节点"))
        assertFalse("Fallback bad HTTP must not claim logged out, got: $fallbackBadHttp", fallbackBadHttp.contains("登录"))
    }
}
