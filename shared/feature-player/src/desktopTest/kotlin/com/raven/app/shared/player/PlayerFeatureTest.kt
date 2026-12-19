package com.raven.app.shared.player

import com.raven.app.shared.bridge.ProxyStreamRequest
import com.raven.app.shared.bridge.port.VideoAbLoop
import com.raven.app.shared.bridge.port.VideoMediaRequest
import com.raven.app.shared.bridge.port.VideoPlaybackStatus
import com.raven.app.shared.bridge.port.VideoPlayerPort
import com.raven.app.shared.bridge.port.VideoPlayerSnapshot
import com.raven.app.shared.bridge.port.VideoSubtitleStyle
import com.raven.app.shared.bridge.port.VideoSubtitleTrack
import com.raven.app.shared.player.model.PlayerKeyAction
import com.raven.app.shared.player.model.SkipSegmentKind
import com.raven.app.shared.player.model.formatPlaybackTime
import com.raven.app.shared.player.state.PlayerStateHolder
import com.raven.app.shared.player.state.ProxyStreamRegistrar
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerFeatureTest {
    private class FakeVideoPlayerPort : VideoPlayerPort {
        val state = MutableStateFlow(VideoPlayerSnapshot())
        override val snapshot: StateFlow<VideoPlayerSnapshot> = state
        var lastLoadedUrl: String? = null

        override suspend fun load(request: VideoMediaRequest) {
            lastLoadedUrl = request.streamUrl
            state.update {
                it.copy(
                    status = VideoPlaybackStatus.PLAYING,
                    positionMs = request.startPositionMs,
                    durationMs = 120_000L,
                    subtitles = request.subtitles,
                )
            }
        }

        override fun play() = state.update { it.copy(status = VideoPlaybackStatus.PLAYING) }
        override fun pause() = state.update { it.copy(status = VideoPlaybackStatus.PAUSED) }
        override fun seekTo(positionMs: Long) = state.update { it.copy(positionMs = positionMs.coerceIn(0L, it.durationMs)) }
        override fun seekBy(deltaMs: Long) = seekTo(state.value.positionMs + deltaMs)
        override fun setSpeed(speed: Float) = state.update { it.copy(speed = speed) }
        override fun setVolume(volumePercent: Int, boostPercent: Int) =
            state.update { it.copy(volumePercent = volumePercent, volumeBoostPercent = boostPercent) }
        override fun setMuted(muted: Boolean) = state.update { it.copy(muted = muted) }
        override fun selectSubtitle(trackId: String?) = state.update { it.copy(activeSubtitleId = trackId) }
        override fun setSubtitleStyle(style: VideoSubtitleStyle) = state.update { it.copy(subtitleStyle = style) }
        override fun setAbLoop(loop: VideoAbLoop?) = state.update { it.copy(abLoop = loop) }
        override fun setHardwareDecoding(enabled: Boolean) = state.update { it.copy(hardwareDecoding = enabled) }
        override fun setDetachedWindow(detached: Boolean) = state.update { it.copy(detachedWindow = detached) }
        override fun setAlwaysOnTop(alwaysOnTop: Boolean) = state.update { it.copy(alwaysOnTop = alwaysOnTop) }
        override fun stop() = state.update { it.copy(status = VideoPlaybackStatus.IDLE, positionMs = 0L) }
        override fun close() = stop()
    }

    @Test
    fun opensMediaThroughProxyAndUnregistersPreviousStream() = runTest {
        val port = FakeVideoPlayerPort()
        val registered = mutableListOf<ProxyStreamRequest>()
        val unregistered = mutableListOf<String>()
        val registrar = object : ProxyStreamRegistrar {
            override suspend fun register(request: ProxyStreamRequest): String {
                registered += request
                return "http://127.0.0.1:42001/stream/${request.streamId}?token=abc"
            }

            override suspend fun unregister(streamId: String) {
                unregistered += streamId
            }
        }
        val holder = PlayerStateHolder(port, backgroundScope, registrar)
        holder.openMedia(VideoMediaRequest("https://cdn.example/a.m3u8", "Ep 1", streamId = "ep1"))
        runCurrent()
        assertEquals(1, registered.size)
        assertTrue(port.lastLoadedUrl?.startsWith("http://127.0.0.1:42001/") == true)
        assertEquals(VideoPlaybackStatus.PLAYING, holder.state.value.playback.status)

        holder.openMedia(VideoMediaRequest("https://cdn.example/b.m3u8", "Ep 2", streamId = "ep2"))
        runCurrent()
        assertEquals(listOf("ep1"), unregistered)
        assertEquals("ep2", holder.state.value.activeStreamId)
    }

    @Test
    fun abLoopCycleAndAutoJumpWorkDeterministically() = runTest {
        val port = FakeVideoPlayerPort()
        val holder = PlayerStateHolder(port, backgroundScope)
        holder.openMedia(VideoMediaRequest("file:///local.mp4", "Local"))
        runCurrent()

        holder.seekTo(10_000L); runCurrent()
        holder.markAbPoint()
        assertEquals(10_000L, holder.state.value.pendingAbStartMs)

        holder.seekTo(25_000L); runCurrent()
        holder.markAbPoint(); runCurrent()
        assertNotNull(holder.state.value.playback.abLoop)
        assertEquals(VideoAbLoop(10_000L, 25_000L), holder.state.value.playback.abLoop)

        // Reaching B jumps back to A
        holder.seekTo(26_000L); runCurrent(); runCurrent()
        assertEquals(10_000L, holder.state.value.playback.positionMs)

        holder.markAbPoint(); runCurrent()
        assertNull(holder.state.value.playback.abLoop)
    }

    @Test
    fun skipSegmentsSubtitlesSpeedVolumeBoostAndDetachedWindowControlsWork() = runTest {
        val port = FakeVideoPlayerPort()
        val holder = PlayerStateHolder(port, backgroundScope)
        val tracks = listOf(VideoSubtitleTrack("zh", "中文字幕", "zh", external = true))
        holder.openMedia(
            VideoMediaRequest(
                streamUrl = "file:///ep.mkv",
                title = "Ep",
                subtitles = tracks,
                introEndMs = 15_000L,
                outroStartMs = 100_000L,
            ),
        )
        runCurrent()

        assertEquals(SkipSegmentKind.INTRO, holder.state.value.activeSkipSegment)
        holder.handleKey(PlayerKeyAction.SKIP_ACTIVE_SEGMENT); runCurrent()
        assertEquals(15_000L, holder.state.value.playback.positionMs)
        assertNull(holder.state.value.activeSkipSegment)

        holder.seekTo(105_000L); runCurrent()
        assertEquals(SkipSegmentKind.OUTRO, holder.state.value.activeSkipSegment)

        holder.setSpeed(9.0f); runCurrent()
        assertEquals(4.0f, holder.state.value.playback.speed)
        holder.setVolume(80, boostPercent = 250); runCurrent()
        assertEquals(200, holder.state.value.playback.volumeBoostPercent)

        holder.selectSubtitle("zh")
        holder.updateSubtitleStyle { it.copy(offsetMs = 9999, fontScale = 3.5f) }
        runCurrent()
        assertEquals("zh", holder.state.value.playback.activeSubtitleId)
        assertEquals(5000, holder.state.value.playback.subtitleStyle.offsetMs)
        assertEquals(2.0f, holder.state.value.playback.subtitleStyle.fontScale)

        holder.setDetachedWindow(true)
        holder.setAlwaysOnTop(true)
        runCurrent()
        assertTrue(holder.state.value.playback.detachedWindow)
        assertTrue(holder.state.value.playback.alwaysOnTop)

        assertEquals("01:05", formatPlaybackTime(65_000L))
        assertEquals("1:01:05", formatPlaybackTime(3_665_000L))
    }
}
