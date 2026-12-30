@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.source.MergingMediaSource.IllegalMergeException
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PlaybackRecoveryTest {
    @Test
    fun cyclicCauseTerminatesWithoutLosingTheOriginalFailure() {
        val first = object : IOException() {
            var reads = 0
            override val cause: Throwable?
                get() {
                    check(++reads < 32) { "Cyclic playback cause was read repeatedly" }
                    return super.cause
                }
        }
        first.initCause(IOException(first))
        val error = PlaybackException("original", first, PlaybackException.ERROR_CODE_UNSPECIFIED)
        assertEquals("original", PlayerEngineState().failurePlan(error).message(error))
        assertTrue(first.reads <= 2)
    }

    @Test
    fun successfulSubtitleRemovalPreventsDecoderRetryAndTerminalError() {
        val run = ListenerRun(subtitleReloaded = true, streamSwitched = true)
        run.listener.onPlayerError(mergeFailure())
        assertEquals(listOf("subtitle"), run.events)
        assertEquals(run.initial, run.state.value)
    }

    @Test
    fun exhaustedSubtitleAndDecoderRecoveryCommitsExactlyOneFailure() {
        val run = ListenerRun()
        run.listener.onPlayerError(mergeFailure())
        assertEquals(listOf("subtitle", "当前清晰度解码失败"), run.events)
        val result = run.state.value
        assertFalse(result.isPlaying)
        assertFalse(result.isBuffering)
        assertEquals(PlaybackException.ERROR_CODE_DECODING_FAILED, result.errorCode)
        assertEquals("当前设备无法解码该清晰度，试试较低画质", result.errorMessage)
        assertEquals(321L, result.positionMs)
        assertNull(result.pendingDowngrade)
    }

    @Test
    fun decoderRetryAfterFailedSubtitleRemovalKeepsPlaybackAlive() {
        val run = ListenerRun(streamSwitched = true)
        run.listener.onPlayerError(mergeFailure())
        assertEquals(listOf("subtitle", "当前清晰度解码失败"), run.events)
        assertEquals(run.initial, run.state.value)
    }

    @Test
    fun transportFailureDoesNotRetryDecoderOrRemoveSubtitles() {
        val run = ListenerRun()
        run.listener.onPlayerError(PlaybackException("timeout", IOException(), PlaybackException.ERROR_CODE_TIMEOUT))
        assertTrue(run.events.isEmpty())
        assertEquals("网络连接中断，请检查网络后重试", run.state.value.errorMessage)
        assertEquals(PlaybackException.ERROR_CODE_TIMEOUT, run.state.value.errorCode)
    }

    @Test
    fun httpCauseOverridesMessageButDoesNotSuppressEligibleDecoderRecovery() {
        val expected = mapOf(
            401 to PlaybackProblem.LOGIN,
            403 to PlaybackProblem.FORBIDDEN,
            404 to PlaybackProblem.EXPIRED,
            410 to PlaybackProblem.EXPIRED,
            429 to PlaybackProblem.RATE_LIMIT,
            503 to PlaybackProblem.HTTP,
        )
        for ((status, reason) in expected) {
            val plan = playbackFailurePlan(PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED, status)
            assertEquals(reason, plan.problem)
            assertEquals(listOf(PlaybackStep.LOG, PlaybackStep.SAME_TIER), plan.steps)
        }
        assertFalse(PlayerSessionController.isDecoderErrorCode(PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED))
        assertFalse(PlayerSessionController.isDecoderErrorCode(PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED))
    }

    @Test
    fun localAndOfflinePlayersNeverTryAnOnlineCandidate() {
        for (state in listOf(PlayerEngineState(isLocal = true), PlayerEngineState(isOffline = true))) {
            assertEquals(
                listOf(PlaybackStep.REMOVE_SUBTITLE, PlaybackStep.LOG),
                state.failurePlan(mergeFailure()).steps,
            )
            assertEquals(listOf(PlaybackStep.LOG, PlaybackStep.PAUSE), state.failurePlan(null).steps)
            val timeout = PlayerSessionController.NO_VIDEO_FRAME_WATCHDOG_MS
            val (rebound, action) = FrameWatchdog(0).tick(timeout, state)
            assertEquals(FrameAction.REBIND, action)
            assertEquals(FrameAction.WAIT, rebound.tick(timeout * 2, state).second)
        }
        assertEquals(
            listOf(PlaybackStep.LOG, PlaybackStep.SAME_TIER, PlaybackStep.PAUSE),
            PlayerEngineState().failurePlan(null).steps,
        )
    }

    @Test
    fun sameTierAndLowerCandidatesMatchThePreviousRulesForAllAttemptSubsets() {
        val streams = listOf("1080p", "720p", "720p", "480p", "auto", "4k").mapIndexed { index, quality ->
            VideoStream(quality, quality, "video-$index")
        }
        fun height(stream: VideoStream) = StreamSelector.extractHeight(stream)
        for (current in streams) {
            val tier = height(current)
            assertEquals(
                streams.filter { height(it) in 1 until tier }.maxByOrNull(::height),
                StreamSelector.lower(streams, current),
            )
            for (mask in 0 until (1 shl streams.size)) {
                val tried = streams.filterIndexed { index, _ -> mask and (1 shl index) != 0 }.map { it.url }.toSet()
                val available = streams.filter { it.url != current.url && it.url !in tried }
                val same = available.firstOrNull { tier > 0 && height(it) == tier }
                val lower = available.filter { height(it) in 1 until tier }.maxByOrNull(::height)
                val compatible = same ?: lower ?: available.filter { height(it) in 1..1080 }.maxByOrNull(::height)
                    ?: available.firstOrNull()
                assertEquals(same, chooseSameTierFallbackStream(streams, current, tried))
                assertEquals(lower, chooseLowerFallbackStream(streams, current, tried))
                assertEquals(compatible, chooseCompatibleFallbackStream(streams, current, tried))
            }
        }
    }

    @Test
    fun rejectedMetadataCannotTriggerAnAutomaticSwitch() {
        val current = VideoStream("720p", "HD", "one")
        val candidate = VideoStream("720p", "\uD800", "two")
        assertNull(chooseSameTierFallbackStream(listOf(candidate), current, emptySet()))
        assertNull(chooseSameTierFallbackStream(emptyList(), current, emptySet()))
    }

    private fun mergeFailure(): PlaybackException = PlaybackException(
        "merge",
        IOException(IllegalMergeException(IllegalMergeException.REASON_PERIOD_COUNT_MISMATCH)),
        PlaybackException.ERROR_CODE_DECODING_FAILED,
    )

    private class ListenerRun(
        subtitleReloaded: Boolean = false,
        streamSwitched: Boolean = false,
    ) {
        val events = mutableListOf<String>()
        val initial = PlayerEngineState(isPlaying = true, isBuffering = true, positionMs = 321L)
        val state = MutableStateFlow(initial)
        val listener = PlayerEngineListener(
            state = state,
            player = { null },
            presentation = PlayerVideoPresentation(state, { 0L }, { false }),
            stallTracker = StallTracker(),
            clockMs = { 10L },
            syncSnapshot = { error("Unexpected sync") },
            fallback = {
                events.add(it)
                streamSwitched
            },
            repeatLoopAtEnd = { false },
            fallbackFromSubtitleMerge = {
                events.add("subtitle")
                subtitleReloaded
            },
        )
    }
}
