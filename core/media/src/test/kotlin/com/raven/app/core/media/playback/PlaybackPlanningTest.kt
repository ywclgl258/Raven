@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.FixedTrackSelection
import androidx.media3.exoplayer.upstream.BandwidthMeter
import com.raven.app.core.model.MediaKind
import java.lang.reflect.Proxy
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.VideoSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPlanningTest {

    private val standardStreams = listOf(
        VideoStream(quality = "1080p", label = "1080p Full HD", url = "https://cdn.example/1080.mp4"),
        VideoStream(quality = "720p", label = "720p HD", url = "https://cdn.example/720.mp4"),
        VideoStream(quality = "480p", label = "480p SD", url = "https://cdn.example/480.mp4"),
        VideoStream(quality = "360p", label = "360p", url = "https://cdn.example/360.mp4"),
    )

    // ---- StreamSelector ----

    @Test
    fun `stream selector respects preferred quality when bandwidth unknown`() {
        val picked1080 = StreamSelector.pick(standardStreams, "1080p", bandwidthKbps = 0)
        assertEquals("1080p", picked1080.quality)

        // Default "auto" falls back to 720p ceiling without mutating preference.
        val pickedAuto = StreamSelector.pick(standardStreams, "auto", bandwidthKbps = 0)
        assertEquals("720p", pickedAuto.quality)
    }

    @Test
    fun `stream selector never lowers preferred quality because of a bandwidth sample`() {
        for (bandwidthKbps in listOf(0, 300, 1_800, 4_000, 7_000)) {
            val picked = StreamSelector.pick(standardStreams, "1080p", bandwidthKbps)
            assertEquals("1080p", picked.quality)
        }
        // Automatic mode still respects the 720p preference ceiling, not transient throughput.
        assertEquals("720p", StreamSelector.pick(standardStreams, "auto", bandwidthKbps = 300).quality)
    }

    @Test
    fun `stream selector handles 4K parsing, afterRefresh, lower, and mergeEstimates`() {
        val streams = listOf(
            VideoStream(quality = "4K", label = "4K UHD", url = "https://cdn.example/4k.mp4"),
            VideoStream(quality = "1080p", label = "1080p", url = "https://cdn.example/1080.mp4"),
        )
        assertEquals(2160, StreamSelector.extractHeight(streams[0]))
        assertEquals(18_000, StreamSelector.requiredKbps(streams[0]))
        assertEquals("1080p", StreamSelector.lower(streams, streams[0])?.quality)
        assertNull(StreamSelector.lower(streams, streams[1]))

        val refreshed = StreamSelector.afterRefresh(
            streams = listOf(
                VideoStream(quality = "1080p", label = "1080p", url = "https://cdn.example/1080-new.mp4"),
                VideoStream(quality = "720p", label = "720p", url = "https://cdn.example/720-new.mp4"),
            ),
            previous = streams[1],
            bandwidthKbps = 2_000,
        )
        assertEquals("https://cdn.example/1080-new.mp4", refreshed.url)

        // A vanished quality falls back to the same tier preference, never a speed-based lower tier.
        val sameTierFallback = StreamSelector.afterRefresh(
            streams = listOf(
                VideoStream(quality = "720p", label = "720p", url = "https://cdn.example/720-new.mp4"),
                VideoStream(quality = "480p", label = "480p", url = "https://cdn.example/480-new.mp4"),
            ),
            previous = streams[1],
            bandwidthKbps = 100,
        )
        assertEquals("720p", sameTierFallback.quality)

        // Observed playback sample overrides probe seed
        assertEquals(5_000, StreamSelector.mergeEstimates(sampledKbps = 5_000, seededKbps = 1_200))
        assertEquals(1_200, StreamSelector.mergeEstimates(sampledKbps = 0, seededKbps = 1_200))
        assertEquals(0, StreamSelector.mergeEstimates(0, 0))
    }

    @Test
    fun unifiedLoadControlCoversEveryQualityWithoutRebuildingThePlayer() {
        val plan = BufferPlanner.UNIFIED_PLAN
        assertEquals(4_000, plan.minMs)
        assertEquals(40_000, plan.maxMs)
        assertEquals(500, plan.forPlaybackMs)
        assertEquals(800, plan.afterRebufferMs)
        // One envelope must be able to describe both 480p and 4K switches.
        assertTrue(plan.maxMs >= BufferPlanner.HIGH_BITRATE_PLAN.maxMs)
        assertTrue(plan.minMs >= BufferPlanner.LOW_NET_PLAN.minMs)
        assertTrue(plan.minMs <= BufferPlanner.HIGH_BITRATE_PLAN.minMs)
    }

    // ---- BufferPlanner ----

    @Test
    fun `buffer planner produces distinct signatures for high, 720p, and strained low-net`() {
        val high = BufferPlanner.plan(streamKbps = 4_500, linkKbps = 10_000)
        assertEquals("8000/40000/500/800", high.signature)

        val std720 = BufferPlanner.plan(streamKbps = 2_500, linkKbps = 5_000)
        assertEquals("4000/15000/500/1000", std720.signature)

        // 3000 kbps * 0.7 = 2100 < 2500 -> strained 720p tightens to low-net buffer
        val strained720 = BufferPlanner.plan(streamKbps = 2_500, linkKbps = 3_000)
        assertEquals("2500/12000/500/1000", strained720.signature)

        val lowStream = BufferPlanner.plan(streamKbps = 1_200, linkKbps = 0)
        assertEquals("2500/12000/500/1000", lowStream.signature)

        assertNotEquals(high.signature, std720.signature)
        assertNotEquals(std720.signature, strained720.signature)
    }

    // ---- StallPolicy & StallTracker ----

    @Test
    fun `stall policy triggers on 6s startup stall, 8s mid-play stall, or 3 stalls in 30s`() {
        // Startup stall (>=6s when position < 5s)
        assertFalse(StallPolicy.shouldDowngrade(bufferingMs = 5_999L, positionMs = 1_000L, stallsInWindow = 1))
        assertEquals(
            StallReason.STARTUP_STALL,
            StallPolicy.evaluateReason(bufferingMs = 6_000L, positionMs = 4_999L, stallsInWindow = 1),
        )
        // At 6s mid-play (>=5s), not enough yet; needs 8s
        assertFalse(StallPolicy.shouldDowngrade(bufferingMs = 6_000L, positionMs = 10_000L, stallsInWindow = 1))
        assertEquals(
            StallReason.MID_PLAY_STALL,
            StallPolicy.evaluateReason(bufferingMs = 8_000L, positionMs = 10_000L, stallsInWindow = 1),
        )
        // Repeated stalls >= 3 in 30s window
        assertEquals(
            StallReason.REPEATED_STALLS,
            StallPolicy.evaluateReason(bufferingMs = 500L, positionMs = 20_000L, stallsInWindow = 3),
        )
    }

    @Test
    fun `stall tracker enforces 20s cooldown and max 2 downgrades per video`() {
        var now = 1_000L
        val tracker = StallTracker(clockMs = { now })

        // First downgrade via 6s startup stall
        tracker.onBufferingChanged(true, now)
        now += 6_000L
        assertEquals(StallDecision.Downgrade(StallReason.STARTUP_STALL), tracker.evaluate(positionMs = 0L, isBuffering = true, nowMs = now))
        tracker.recordDowngrade(now)
        assertEquals(1, tracker.downgradeCount)

        // During 20s cooldown, even a 10s stall must hold
        now += 5_000L
        tracker.onBufferingChanged(true, now)
        now += 10_000L // total elapsed since downgrade = 15s < 20s
        assertEquals(StallDecision.Hold, tracker.evaluate(positionMs = 12_000L, isBuffering = true, nowMs = now))

        // After 20s cooldown expires, 3 stalls within 30s triggers second downgrade
        now += 10_000L // 25s since downgrade
        tracker.onBufferingChanged(false, now)
        tracker.onBufferingChanged(true, now)
        tracker.onBufferingChanged(false, now + 500L)
        tracker.onBufferingChanged(true, now + 1_000L)
        tracker.onBufferingChanged(false, now + 1_500L)
        tracker.onBufferingChanged(true, now + 2_000L)
        assertEquals(
            StallDecision.Downgrade(StallReason.REPEATED_STALLS),
            tracker.evaluate(positionMs = 30_000L, isBuffering = true, nowMs = now + 2_000L),
        )
        tracker.recordDowngrade(now + 2_000L)
        assertEquals(2, tracker.downgradeCount)

        // Third downgrade is strictly blocked (max 2 downgrades per video)
        now += 60_000L
        tracker.onBufferingChanged(true, now)
        now += 15_000L
        assertEquals(StallDecision.Hold, tracker.evaluate(positionMs = 50_000L, isBuffering = true, nowMs = now))

        // Reset clears counters for next video
        tracker.reset()
        assertEquals(0, tracker.downgradeCount)
    }

    @Test
    fun `stall tracker recordPrompt enforces 20s cooldown without consuming downgrade quota`() {
        var now = 1_000L
        val tracker = StallTracker(clockMs = { now })

        tracker.onBufferingChanged(true, now)
        now += 6_000L
        assertEquals(
            StallDecision.Downgrade(StallReason.STARTUP_STALL),
            tracker.evaluate(positionMs = 0L, isBuffering = true, nowMs = now),
        )
        tracker.recordPrompt(now)
        assertEquals(0, tracker.downgradeCount)

        // Cooldown blocks another prompt for 20s
        now += 10_000L
        tracker.onBufferingChanged(true, now)
        now += 8_000L
        assertEquals(StallDecision.Hold, tracker.evaluate(positionMs = 10_000L, isBuffering = true, nowMs = now))

        // After cooldown expires, two actual downgrades are still allowed
        now += 15_000L
        tracker.onBufferingChanged(true, now)
        now += 8_000L
        assertEquals(
            StallDecision.Downgrade(StallReason.MID_PLAY_STALL),
            tracker.evaluate(positionMs = 20_000L, isBuffering = true, nowMs = now),
        )
        tracker.recordDowngrade(now)
        assertEquals(1, tracker.downgradeCount)
    }

    @Test
    fun `buffer planner configures 25s keyframe back-buffer and memory-class byte ceiling`() {
        assertEquals(25_000, BufferPlan.DEFAULT_BACK_BUFFER_MS)
        val defaultPlan = BufferPlan(
            minMs = 8_000,
            maxMs = 40_000,
            forPlaybackMs = 500,
            afterRebufferMs = 800,
        )
        assertEquals(BufferPlan.DEFAULT_BACK_BUFFER_MS, defaultPlan.backBufferMs)
        assertEquals("8000/40000/500/800", defaultPlan.signature)

        val lowMemBytes = BufferPlanner.targetBufferBytesForMemoryClass(64)
        val midMemBytes = BufferPlanner.targetBufferBytesForMemoryClass(256)
        val highMemBytes = BufferPlanner.targetBufferBytesForMemoryClass(512)
        assertEquals(32 * 1024 * 1024, lowMemBytes)
        assertEquals(64 * 1024 * 1024, highMemBytes)
        assertTrue(lowMemBytes <= midMemBytes && midMemBytes <= highMemBytes)
    }

    @Test
    fun `video source refreshDownloadStreams prioritizes downloadStreams over streams`() = runTest {
        val dl = VideoStream(quality = "1080p", label = "1080p", url = "https://cdn.example/dl.mp4", isHls = false)
        val view = VideoStream(quality = "1080p", label = "1080p", url = "https://cdn.example/view.m3u8", isHls = true)
        val source = object : VideoSource {
            override suspend fun loadVideoDetail(url: String): VideoDetail = VideoDetail(
                item = com.raven.app.core.model.MediaItem(
                    siteId = SiteId.R34V,
                    id = "1",
                    url = url,
                    kind = MediaKind.VIDEO,
                    title = "Test",
                ),
                streams = listOf(view),
                downloadStreams = listOf(dl),
            )
        }
        val refreshed = source.refreshDownloadStreams("https://rule34video.com/video/1/")
        assertEquals(listOf("https://cdn.example/dl.mp4", "https://cdn.example/view.m3u8"), refreshed.map { it.url })
    }

    @Test
    fun `same-tier fallback never lowers resolution and lower-tier helper selects next lower stream`() {
        val hls1080 = VideoStream("1080p", "1080p HLS", "https://cdn.example/1080.m3u8", isHls = true)
        val mp41080 = VideoStream("1080p", "1080p MP4", "https://cdn.example/1080.mp4", isHls = false)
        val mp4720 = VideoStream("720p", "720p", "https://cdn.example/720.mp4", isHls = false)
        val mp4480 = VideoStream("480p", "480p", "https://cdn.example/480.mp4", isHls = false)
        val streams = listOf(hls1080, mp41080, mp4720, mp4480)

        assertEquals(mp41080, chooseSameTierFallbackStream(streams, hls1080, setOf(hls1080.url)))
        assertNull(chooseSameTierFallbackStream(streams, hls1080, setOf(hls1080.url, mp41080.url)))
        assertEquals(mp4720, chooseLowerFallbackStream(streams, mp41080, setOf(hls1080.url, mp41080.url)))
    }

    @Test
    fun `non-downgrading track selection factory locks video track to highest resolution`() {
        val group = TrackGroup(
            Format.Builder().setSampleMimeType("video/avc").setWidth(854).setHeight(480).setAverageBitrate(800_000).build(),
            Format.Builder().setSampleMimeType("video/avc").setWidth(1920).setHeight(1080).setAverageBitrate(4_500_000).build(),
            Format.Builder().setSampleMimeType("video/avc").setWidth(1280).setHeight(720).setAverageBitrate(2_500_000).build(),
        )
        val factory = NonDowngradingVideoTrackSelectionFactory()
        val bandwidthMeter = Proxy.newProxyInstance(
            BandwidthMeter::class.java.classLoader,
            arrayOf(BandwidthMeter::class.java),
        ) { _, method, _ ->
            if (method.returnType == Long::class.javaPrimitiveType) 1_000_000L else null
        } as BandwidthMeter
        val selections = factory.createTrackSelections(
            arrayOf(ExoTrackSelection.Definition(group, 0, 1, 2)),
            bandwidthMeter,
            MediaSource.MediaPeriodId(Any()),
            Timeline.EMPTY,
        )
        val selection = selections[0]
        assertTrue(selection is FixedTrackSelection)
        assertEquals(1, selection!!.selectedIndexInTrackGroup)
    }
}
