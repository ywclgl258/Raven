package com.raven.app.core.media.playback

import androidx.media3.common.Player
import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.MediaEffect
import com.raven.app.core.media.MediaEvent
import com.raven.app.core.media.driveMedia
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import com.raven.app.core.network.NativePublicRead
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSessionContractTest {
    @Test
    fun stale_player_callback_is_ignored() = runTest {
        val main = StandardTestDispatcher(testScheduler)
        val state = MutableStateFlow(video("original"))
        val switched = mutableListOf<VideoStream>()
        var generation = 1L
        val recovery = PlayerStreamRecovery(
            state,
            CustomAppDispatchers(main),
            LinkSpeedEstimator(context = null, routeEpochProvider = { 0L }, clockMs = { 0L }),
            generation = { generation },
            switchStream = { stream, _, _ -> switched += stream },
        )

        val staleResponse = CompletableDeferred<List<VideoStream>>()
        val result = async { recovery.refresh { staleResponse.await() } }
        testScheduler.runCurrent()
        assertTrue(state.value.hasRefreshedExpiredStream)
        assertFalse(recovery.refresh { throw AssertionError("Duplicate refresh") })

        generation++
        val reserved = state.value
        staleResponse.complete(listOf(stream("stale")))
        testScheduler.runCurrent()
        assertFalse(result.await())
        assertTrue(switched.isEmpty())
        assertEquals(reserved, state.value)

        val replacement = video("replacement")
        state.value = replacement
        val interrupted = CompletableDeferred<List<VideoStream>>()
        val old = async { recovery.refresh { interrupted.await() } }
        testScheduler.runCurrent()
        assertTrue(state.value.hasRefreshedExpiredStream)
        assertFalse(recovery.invalidateRefresh())
        generation++
        val selected = stream("manual")
        val manual = replacement.copy(
            currentStream = selected,
            availableStreams = replacement.availableStreams + selected,
        )
        state.value = manual
        val pending = CompletableDeferred<List<VideoStream>>()
        val active = async { recovery.refresh { pending.await() } }
        testScheduler.runCurrent()
        interrupted.complete(listOf(stream("obsolete")))
        assertFalse(old.await())
        assertEquals(manual.copy(hasRefreshedExpiredStream = true), state.value)
        assertTrue(switched.isEmpty())

        // A manual choice can also supersede a response within the same generation.
        val previous = manual.availableStreams.first()
        state.value = state.value.copy(currentStream = previous)
        pending.complete(listOf(stream("superseded")))
        assertFalse(active.await())
        assertEquals(manual.copy(currentStream = previous), state.value)
        assertTrue(switched.isEmpty())

        for (restricted in listOf(manual.copy(isOffline = true), manual.copy(isLocal = true))) {
            state.value = restricted
            assertFalse(recovery.refresh { throw AssertionError("Unexpected network request") })
            assertFalse(recovery.tryCompatibleStream("decoder"))
            assertFalse(recovery.suggestLowerStream("stall"))
            assertEquals(restricted, state.value)
        }
        assertTrue(switched.isEmpty())
        state.value = manual
        val fresh = stream("fresh")
        assertTrue(recovery.refresh { listOf(fresh) })
        assertEquals(listOf(fresh), switched)
        assertEquals(listOf(fresh), state.value.availableStreams)

        assertPlaybackDecisions()
    }

    @Test
    fun media_range_uses_rust() {
        val rangeRequest = Request.Builder()
            .url("https://cdn.example.test/video.mp4")
            .header("Range", "bytes=0-11")
            .build()

        val full = rangeRequest.newBuilder().removeHeader("Range").build()
        val conditional = rangeRequest.newBuilder().header("If-Range", "\"revision-1\"").build()
        for (request in listOf(full, rangeRequest, conditional)) {
            fun tag(isCast: Boolean = false, signed: Boolean = false) =
                MediaTransportDataSourceFactory.tagMediaRequest(
                    request = request,
                    resolvedSiteId = SiteId.ASMR100,
                    isCast = isCast,
                    signedOriginCheck = { signed },
                )

            val tagged = tag()
            val requestTag = requireNotNull(tagged.tag(SiteRequestTag::class.java))
            assertEquals(SiteRequestKind.MEDIA, requestTag.siteRequest?.kind)
            assertEquals(request.headers, tagged.headers)
            assertEquals(0, requireNotNull(tagged.tag(NativePublicRead::class.java)).limit)
            assertNull(tag(isCast = true).tag(NativePublicRead::class.java))
            assertNull(tag(signed = true).tag(NativePublicRead::class.java))
        }
    }

    private companion object {
        fun assertPlaybackDecisions() {
            if (java.lang.Boolean.getBoolean("raven.rustAutoLoad")) assertTrue(RustParsers.available)
            fun effects(event: MediaEvent) = buildList<MediaEffect> {
                driveMedia(event) { add(it) }
            }
            assertEquals(listOf(MediaEffect.REMOVE_SESSION, MediaEffect.ADD_SESSION), effects(MediaEvent.AUDIO_ATTACH))
            assertEquals(
                listOf(MediaEffect.CANCEL_OBSERVER, MediaEffect.REMOVE_SESSION, MediaEffect.CANCEL_SCOPE, MediaEffect.CLEAR_LISTENER),
                effects(MediaEvent.AUDIO_DESTROY),
            )
            assertEquals(
                listOf(MediaEffect.STOP_HANDOFF, MediaEffect.RELEASE_SESSION, MediaEffect.CLEAR_PLAYER),
                effects(MediaEvent.RELEASE),
            )

            // Media3 handles focus and unplug events before the player snapshot reaches opcode 717.
            val playing = AudioPlaybackSample(2, 0, 10_000L, 60_000L, Player.STATE_READY, true, true, false)
            fun expect(sample: AudioPlaybackSample, poll: Int, buffering: Boolean = false) {
                val expected = AudioTick(0, 10_000L, 60_000L, buffering, false, poll, AudioHistoryAction.UPDATE)
                assertEquals(expected, sample.local(null))
                if (RustParsers.available) assertEquals(expected, sample.native(null))
            }
            val suppressed = playing.copy(playing = false)
            val paused = suppressed.copy(playWhenReady = false)
            expect(suppressed, 0)
            expect(suppressed.copy(status = Player.STATE_BUFFERING), 500, buffering = true)
            expect(playing, 500)
            expect(paused, 0)
            expect(paused.copy(status = Player.STATE_BUFFERING), 0)
        }

        fun video(mediaId: String): PlayerEngineState {
            val current = stream(mediaId)
            return PlayerEngineState(
                siteId = SiteId.HANIME1,
                mediaId = mediaId,
                currentStream = current,
                availableStreams = listOf(current),
            )
        }

        fun stream(version: String) = VideoStream("720p", "720p", "https://example.invalid/$version.mp4")
    }
}
