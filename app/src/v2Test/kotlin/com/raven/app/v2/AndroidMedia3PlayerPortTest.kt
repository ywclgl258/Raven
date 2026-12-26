package com.raven.app.v2

import android.view.TextureView
import com.raven.app.core.media.playback.RavenPlaybackService
import com.raven.app.feature.widget.RavenWidget
import com.raven.app.shared.bridge.port.VideoAbLoop
import com.raven.app.shared.bridge.port.VideoMediaRequest
import com.raven.app.shared.bridge.port.VideoPlaybackStatus
import com.raven.app.shared.bridge.port.VideoSubtitleStyle
import com.raven.app.shared.bridge.port.VideoSubtitleTrack
import com.raven.app.v2.player.AndroidMedia3PlayerPort
import com.raven.app.v2.player.Media3PlayerBackend
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidMedia3PlayerPortTest {

    private class FakeMedia3Backend(
        private val onStatus: (VideoPlaybackStatus, Long, Long, String?) -> Unit,
    ) : Media3PlayerBackend {
        var lastLoaded: VideoMediaRequest? = null
        var playing: Boolean = false
        var lastSeekMs: Long? = null
        var lastSpeed: Float? = null
        var lastVolumePercent: Int? = null
        var lastBoostGainMb: Int? = null
        var mutedFlag: Boolean = false
        var selectedSubtitle: VideoSubtitleTrack? = null
        var appliedSubtitleStyle: VideoSubtitleStyle? = null
        var stopped: Boolean = false
        var closed: Boolean = false

        override fun load(request: VideoMediaRequest) {
            lastLoaded = request
            playing = true
            onStatus(VideoPlaybackStatus.PLAYING, 120_000L, 15_000L, null)
        }

        override fun attachTextureView(view: TextureView) = Unit
        override fun detachTextureView(view: TextureView) = Unit

        override fun play() {
            playing = true
            onStatus(VideoPlaybackStatus.PLAYING, 120_000L, 15_000L, null)
        }

        override fun pause() {
            playing = false
            onStatus(VideoPlaybackStatus.PAUSED, 120_000L, 15_000L, null)
        }

        override fun seekTo(positionMs: Long) {
            lastSeekMs = positionMs
        }

        override fun setSpeed(speed: Float) {
            lastSpeed = speed
        }

        override fun setVolume(volumePercent: Int, boostGainMillibels: Int) {
            lastVolumePercent = volumePercent
            lastBoostGainMb = boostGainMillibels
        }

        override fun setMuted(muted: Boolean) {
            mutedFlag = muted
        }

        override fun selectSubtitle(track: VideoSubtitleTrack?) {
            selectedSubtitle = track
        }

        override fun setSubtitleStyle(style: VideoSubtitleStyle) {
            appliedSubtitleStyle = style
        }

        override fun stop() {
            stopped = true
            playing = false
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun controlsClampValuesMapLoudnessGainAndTriggerPipCallback() = runTest {
        var backendRef: FakeMedia3Backend? = null
        var pipRequested = false
        val port = AndroidMedia3PlayerPort(
            backendFactory = { cb -> FakeMedia3Backend(cb).also { backendRef = it } },
            onRequestPip = { pipRequested = true },
        )
        val backend = checkNotNull(backendRef)

        val sub = VideoSubtitleTrack(id = "zh", label = "中文", language = "zh", url = "http://127.0.0.1:9000/sub.vtt", external = true)
        port.load(
            VideoMediaRequest(
                streamUrl = "http://127.0.0.1:9000/stream/v1?token=abc",
                title = "Demo Video",
                startPositionMs = 5_000L,
                subtitles = listOf(sub),
            ),
        )
        assertEquals(VideoPlaybackStatus.PLAYING, port.snapshot.value.status)
        assertEquals(5_000L, port.snapshot.value.positionMs)
        assertEquals(120_000L, port.snapshot.value.durationMs)
        assertFalse(port.snapshot.value.detachedWindow)

        port.pause()
        assertEquals(VideoPlaybackStatus.PAUSED, port.snapshot.value.status)
        port.play()
        assertEquals(VideoPlaybackStatus.PLAYING, port.snapshot.value.status)

        port.seekBy(10_000L)
        assertEquals(15_000L, backend.lastSeekMs)
        port.seekTo(999_999L)
        assertEquals(120_000L, backend.lastSeekMs)

        port.setSpeed(9.0f)
        assertEquals(AndroidMedia3PlayerPort.MAX_SPEED, backend.lastSpeed)
        port.setSpeed(0.05f)
        assertEquals(AndroidMedia3PlayerPort.MIN_SPEED, backend.lastSpeed)

        assertEquals(0, AndroidMedia3PlayerPort.gainMillibelsFor(100))
        assertEquals(750, AndroidMedia3PlayerPort.gainMillibelsFor(150))
        assertEquals(1_500, AndroidMedia3PlayerPort.gainMillibelsFor(200))
        port.setVolume(volumePercent = 85, boostPercent = 150)
        assertEquals(85, backend.lastVolumePercent)
        assertEquals(750, backend.lastBoostGainMb)

        port.setMuted(true)
        assertTrue(backend.mutedFlag)

        port.selectSubtitle("zh")
        assertEquals("zh", backend.selectedSubtitle?.id)
        port.selectSubtitle("unknown")
        assertNull(backend.selectedSubtitle)

        val style = VideoSubtitleStyle(fontScale = 1.25f, offsetMs = -250, bottomMarginPercent = 10, bold = true)
        port.setSubtitleStyle(style)
        assertEquals(style, port.snapshot.value.subtitleStyle)

        val loop = VideoAbLoop(startMs = 2_000L, endMs = 8_000L)
        port.setAbLoop(loop)
        assertEquals(loop, port.snapshot.value.abLoop)

        port.setDetachedWindow(true)
        assertTrue(pipRequested)
        assertTrue(port.snapshot.value.detachedWindow)

        port.stop()
        assertTrue(backend.stopped)
        assertEquals(VideoPlaybackStatus.IDLE, port.snapshot.value.status)

        port.close()
        assertTrue(backend.closed)
    }

    @Test
    fun legacyPlaybackServiceAndGlanceWidgetRemainIntact() {
        assertNotNull(RavenPlaybackService::class.java)
        assertNotNull(RavenWidget::class.java)
    }
}
