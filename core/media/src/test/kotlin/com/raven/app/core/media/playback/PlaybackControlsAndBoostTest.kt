@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.sitespi.SiteRegistry
import java.lang.reflect.Proxy
import java.net.Proxy as NetProxy
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackControlsAndBoostTest {

    private class FakePlayerState(
        var playbackState: Int = Player.STATE_READY,
        var playWhenReady: Boolean = false,
        var mediaItemCount: Int = 1,
        var duration: Long = C.TIME_UNSET,
        var currentPosition: Long = 0L,
        val videoFormat: Format? = null,
    ) {
        val calls = mutableListOf<String>()

        fun asPlayer(): ExoPlayer = Proxy.newProxyInstance(
            ExoPlayer::class.java.classLoader,
            arrayOf(ExoPlayer::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getPlaybackState" -> playbackState
                "getPlayWhenReady" -> playWhenReady
                "getMediaItemCount" -> mediaItemCount
                "getDuration" -> duration
                "getVideoFormat" -> videoFormat
                "getPlaybackParameters" -> PlaybackParameters.DEFAULT
                "getCurrentPosition" -> currentPosition
                "isPlaying" -> playWhenReady && playbackState == Player.STATE_READY
                "seekTo" -> {
                    val formatted = args?.joinToString(",") ?: ""
                    calls += "seekTo($formatted)"
                    Unit
                }
                "prepare" -> {
                    calls += "prepare()"
                    Unit
                }
                "play" -> {
                    calls += "play()"
                    playWhenReady = true
                    Unit
                }
                "pause" -> {
                    calls += "pause()"
                    playWhenReady = false
                    Unit
                }
                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    Float::class.javaPrimitiveType -> 0f
                    else -> null
                }
            }
        } as ExoPlayer
    }

    @Test
    fun `clampSeekPositionMs never crashes on negative seek when duration is unknown`() {
        // Reproduces AudioPlaybackController rewinding 10s while duration == null (TIME_UNSET)
        assertEquals(0L, clampSeekPositionMs(positionMs = -10_000L, durationMs = null))
        assertEquals(0L, clampSeekPositionMs(positionMs = -10_000L, durationMs = -1L))
        assertEquals(0L, clampSeekPositionMs(positionMs = -10_000L, durationMs = 0L))
        assertEquals(15_000L, clampSeekPositionMs(positionMs = 15_000L, durationMs = null))

        // With known duration, clamps inside [0, duration]
        assertEquals(0L, clampSeekPositionMs(positionMs = -5_000L, durationMs = 60_000L))
        assertEquals(30_000L, clampSeekPositionMs(positionMs = 30_000L, durationMs = 60_000L))
        assertEquals(60_000L, clampSeekPositionMs(positionMs = 90_000L, durationMs = 60_000L))
    }

    @Test
    fun `prepareForPlay restarts STATE_ENDED from zero and prepares STATE_IDLE`() {
        // Audio multi-track replay seeks to (0, 0L)
        val audioEnded = FakePlayerState(playbackState = Player.STATE_ENDED, mediaItemCount = 3)
        assertTrue(prepareForPlay(audioEnded.asPlayer(), restartAtFirstTrack = true))
        assertEquals(listOf("seekTo(0,0)"), audioEnded.calls)

        // Video single-item replay seeks to 0L
        val videoEnded = FakePlayerState(playbackState = Player.STATE_ENDED, mediaItemCount = 1)
        assertTrue(prepareForPlay(videoEnded.asPlayer(), restartAtFirstTrack = false))
        assertEquals(listOf("seekTo(0)"), videoEnded.calls)

        // Idle player with media items prepares before playing
        val idle = FakePlayerState(playbackState = Player.STATE_IDLE, mediaItemCount = 1)
        assertFalse(prepareForPlay(idle.asPlayer(), restartAtFirstTrack = false))
        assertEquals(listOf("prepare()"), idle.calls)

        // Idle player with zero items does not call prepare
        val emptyIdle = FakePlayerState(playbackState = Player.STATE_IDLE, mediaItemCount = 0)
        assertFalse(prepareForPlay(emptyIdle.asPlayer(), restartAtFirstTrack = false))
        assertTrue(emptyIdle.calls.isEmpty())
    }

    @Test
    fun `shouldPauseOnToggle allows pausing while buffering and replays when ended`() {
        val buffering = FakePlayerState(playbackState = Player.STATE_BUFFERING, playWhenReady = true)
        assertTrue(shouldPauseOnToggle(buffering.asPlayer()))

        val playing = FakePlayerState(playbackState = Player.STATE_READY, playWhenReady = true)
        assertTrue(shouldPauseOnToggle(playing.asPlayer()))

        val paused = FakePlayerState(playbackState = Player.STATE_READY, playWhenReady = false)
        assertFalse(shouldPauseOnToggle(paused.asPlayer()))

        // Ended with playWhenReady=true must NOT pause; toggle must replay instead
        val ended = FakePlayerState(playbackState = Player.STATE_ENDED, playWhenReady = true)
        assertFalse(shouldPauseOnToggle(ended.asPlayer()))
    }

    @Test
    fun `volume boost clamps 100 to 200, rebinds on audio session change, and releases safely`() {
        class FakeEffect(val sessionId: Int, val throwOnRelease: Boolean = false) : VolumeBoostEffect {
            var gainMb: Int = 0
            var active: Boolean = false
            var released: Boolean = false
            override fun setTargetGain(gainMillibels: Int) {
                gainMb = gainMillibels
            }
            override fun setEnabled(enabled: Boolean) {
                active = enabled
            }
            override fun release() {
                released = true
                if (throwOnRelease) error("hal release failure")
            }
        }

        val created = mutableListOf<FakeEffect>()
        val boost = PlayerVolumeBoost { sessionId ->
            FakeEffect(sessionId, throwOnRelease = sessionId == 42).also(created::add)
        }

        // Default 100% creates no enhancer
        assertEquals(100, boost.setBoostPercent(80, currentAudioSessionId = 10))
        assertTrue(created.isEmpty())

        // 150% binds to session 10 with 750 mB gain
        assertEquals(150, boost.setBoostPercent(150, currentAudioSessionId = 10))
        assertEquals(1, created.size)
        assertEquals(10, created[0].sessionId)
        assertEquals(750, created[0].gainMb)
        assertTrue(created[0].active)
        assertFalse(created[0].released)

        // Clamping > 200 reuses existing enhancer on same session
        assertEquals(200, boost.setBoostPercent(250, currentAudioSessionId = 10))
        assertEquals(1, created.size)
        assertEquals(PlayerVolumeBoost.MAX_GAIN_MILLIBELS, created[0].gainMb)

        // Session ID change releases old enhancer and binds new one
        boost.onAudioSessionIdChanged(42)
        assertTrue(created[0].released)
        assertEquals(2, created.size)
        assertEquals(42, created[1].sessionId)
        assertEquals(PlayerVolumeBoost.MAX_GAIN_MILLIBELS, created[1].gainMb)
        assertTrue(created[1].active)

        // Release swallows HAL exception and resets boostPercent to 100
        boost.release()
        assertTrue(created[1].released)
        assertEquals(100, boost.boostPercent)

        // Setting 100% disables and releases active enhancer
        assertEquals(160, boost.setBoostPercent(160, currentAudioSessionId = 77))
        assertEquals(3, created.size)
        assertEquals(100, boost.setBoostPercent(100, currentAudioSessionId = 77))
        assertTrue(created[2].released)
        assertFalse(created[2].active)
    }

    @Test
    fun `audio progress and video dimensions cannot replace a rendered frame`() {
        val source = FakePlayerState(playWhenReady = true, videoFormat = Format.Builder().setSampleMimeType("video/avc").build())
        val player = source.asPlayer()
        val state = MutableStateFlow(PlayerEngineState())
        val clock = { source.currentPosition }
        val presentation = PlayerVideoPresentation(state, clock, tryFallbackToCompatibleStream = { false })
        val listener = PlayerEngineListener(
            state, { player }, presentation, StallTracker(clock), clock,
            syncSnapshot = {}, fallback = { false }, repeatLoopAtEnd = { false }, fallbackFromSubtitleMerge = { false },
        )
        listener.onVideoSizeChanged(VideoSize(406, 720))
        assertFalse(state.value.isVideoFrameReady)
        repeat(3) {
            presentation.snapshot(player, clearError = false, displayingVideo = true)
            assertFalse(state.value.isVideoFrameReady)
            source.currentPosition += PlayerSessionController.NO_VIDEO_FRAME_WATCHDOG_MS
        }
        assertEquals(1L, state.value.videoRecoveryGeneration)
        listener.onRenderedFirstFrame()
        presentation.snapshot(player, clearError = false, displayingVideo = true)
        assertTrue(state.value.isVideoFrameReady)
        assertEquals(1L, state.value.videoRecoveryGeneration)
    }

    @Test
    fun `watchdog attempts lossless surface rebind before suggesting downgrade`() {
        val source = FakePlayerState(playWhenReady = true, videoFormat = Format.Builder().setSampleMimeType("video/avc").build())
        val player = source.asPlayer()
        val state = MutableStateFlow(PlayerEngineState())
        val clock = { source.currentPosition }
        val fallbackReasons = mutableListOf<String>()
        val downgradeReasons = mutableListOf<String>()
        val presentation = PlayerVideoPresentation(
            state = state,
            clockMs = clock,
            tryFallbackToCompatibleStream = { reason ->
                fallbackReasons += reason
                false
            },
            suggestDowngrade = { reason ->
                downgradeReasons += reason
                true
            },
        )
        // First watchdog tick arms the start time; second tick triggers lossless Surface rebind first.
        presentation.snapshot(player, clearError = false, displayingVideo = true)
        source.currentPosition += PlayerSessionController.NO_VIDEO_FRAME_WATCHDOG_MS
        presentation.snapshot(player, clearError = false, displayingVideo = true)
        assertEquals(1L, state.value.videoRecoveryGeneration)
        assertTrue(fallbackReasons.isEmpty())
        assertTrue(downgradeReasons.isEmpty())

        // Subsequent watchdog tick tries same-tier fallback, then suggests user-confirmed downgrade.
        source.currentPosition += PlayerSessionController.NO_VIDEO_FRAME_WATCHDOG_MS
        presentation.snapshot(player, clearError = false, displayingVideo = true)
        assertEquals(listOf("当前画质长时间无画面"), fallbackReasons)
        assertEquals(listOf("长时间无画面"), downgradeReasons)
    }

    @Test
    fun `video presentation resets frame ready flag when returning from background audio`() {
        val state = MutableStateFlow(PlayerEngineState(isInitialized = true, isVideoFrameReady = true))
        val presentation = PlayerVideoPresentation(state, clockMs = { 0L }, tryFallbackToCompatibleStream = { false })

        presentation.reset()

        assertFalse(state.value.isVideoFrameReady)
    }

    @Test
    fun `media transport lanCastClient isolates cookies, proxy, and redirects`() {
        val sharedMediaClient = com.raven.app.core.network.RavenHttpClient()
        val factory = MediaTransportDataSourceFactory(
            mediaClient = sharedMediaClient,
            siteRegistryProvider = { SiteRegistry(emptyList()) },
        )

        val castClient = factory.lanCastClient
        assertEquals(CookieJar.NO_COOKIES, castClient.cookieJar)
        assertEquals(NetProxy.NO_PROXY, castClient.proxy)
        assertFalse(castClient.followSslRedirects)
        assertTrue(castClient.isolated)
        assertTrue(castClient.publicOnly)
    }

    @Test
    fun `media transport reuses originCalls result across data sources`() {
        var calls = 0
        val baseClient = com.raven.app.core.network.RavenHttpClient()
        val factory = MediaTransportDataSourceFactory(
            mediaClient = baseClient,
            originCalls = { client ->
                calls++
                client
            },
            siteRegistryProvider = { SiteRegistry(emptyList()) },
        )

        val dataSourceFactory = factory.createFactory()
        dataSourceFactory.createDataSource()
        dataSourceFactory.createDataSource()
        factory.createFactory().createDataSource()
        assertEquals(1, calls)
    }

    @Test
    fun `rust media data source caps error body reads at 64 KiB`() {
        val small = "not found".toByteArray()
        val readSmall = RustMediaDataSource.readBoundedErrorBody(small.inputStream())
        assertEquals("not found", readSmall.decodeToString())

        val oversized = ByteArray(RustMediaDataSource.MAX_ERROR_BODY_BYTES + 4096) { 0x2A }
        val readOversized = RustMediaDataSource.readBoundedErrorBody(oversized.inputStream())
        assertEquals(RustMediaDataSource.MAX_ERROR_BODY_BYTES, readOversized.size)
    }

    @Test
    fun `audio repeat mode cycles cleanly and roundtrips ExoPlayer repeat constants`() {
        assertEquals(AudioRepeatMode.REPEAT_ALL, AudioRepeatMode.SEQUENTIAL.next())
        assertEquals(AudioRepeatMode.REPEAT_ONE, AudioRepeatMode.REPEAT_ALL.next())
        assertEquals(AudioRepeatMode.SEQUENTIAL, AudioRepeatMode.REPEAT_ONE.next())

        for (mode in AudioRepeatMode.entries) {
            assertEquals(mode, AudioRepeatMode.fromExoRepeatMode(mode.toExoRepeatMode()))
        }
        assertEquals(Player.REPEAT_MODE_OFF, AudioRepeatMode.SEQUENTIAL.toExoRepeatMode())
        assertEquals(Player.REPEAT_MODE_ALL, AudioRepeatMode.REPEAT_ALL.toExoRepeatMode())
        assertEquals(Player.REPEAT_MODE_ONE, AudioRepeatMode.REPEAT_ONE.toExoRepeatMode())
    }

    @Test
    fun `audio sleep timer formatting bounds and track boundary rules behave deterministically`() {
        assertFalse(AudioSleepTimerState().isActive)
        assertEquals("", AudioSleepTimerState().formattedRemaining)

        val timedMinutes = AudioSleepTimerState(remainingMs = 15 * 60_000L, durationMinutes = 15)
        assertTrue(timedMinutes.isActive)
        assertEquals("15:00", timedMinutes.formattedRemaining)

        val timedHours = AudioSleepTimerState(remainingMs = 3_905_000L, durationMinutes = 65)
        assertEquals("1:05:05", timedHours.formattedRemaining)

        val afterTrack = AudioSleepTimerState(stopAfterCurrentTrack = true)
        assertTrue(afterTrack.isActive)
        assertEquals("本轨后停", afterTrack.formattedRemaining)

        assertEquals(null, normalizeAudioSleepMinutes(0))
        assertEquals(null, normalizeAudioSleepMinutes(-5))
        assertEquals(1, normalizeAudioSleepMinutes(1))
        assertEquals(45, normalizeAudioSleepMinutes(45))
        assertEquals(180, normalizeAudioSleepMinutes(180))
        assertEquals(null, normalizeAudioSleepMinutes(181))

        assertEquals(5_000L, computeAudioSleepRemainingMs(deadlineElapsedMs = 20_000L, nowElapsedMs = 15_000L))
        assertEquals(0L, computeAudioSleepRemainingMs(deadlineElapsedMs = 20_000L, nowElapsedMs = 25_000L))

        assertTrue(shouldPauseOnAudioTrackTransition(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, stopAfterCurrentTrack = true))
        assertTrue(shouldPauseOnAudioTrackTransition(Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT, stopAfterCurrentTrack = true))
        assertFalse(shouldPauseOnAudioTrackTransition(Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, stopAfterCurrentTrack = true))
        assertFalse(shouldPauseOnAudioTrackTransition(Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, stopAfterCurrentTrack = true))
        assertFalse(shouldPauseOnAudioTrackTransition(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, stopAfterCurrentTrack = false))

        assertTrue(shouldClearStopAfterTrackOnPlaybackState(Player.STATE_ENDED, stopAfterCurrentTrack = true))
        assertFalse(shouldClearStopAfterTrackOnPlaybackState(Player.STATE_READY, stopAfterCurrentTrack = true))
        assertFalse(shouldClearStopAfterTrackOnPlaybackState(Player.STATE_ENDED, stopAfterCurrentTrack = false))
    }
}
