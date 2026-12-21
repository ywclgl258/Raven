package com.raven.app.core.media.playback

import androidx.media3.common.Player
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioProgressRecorderTest {
    @Test
    fun recordsBackgroundTrackChangeAndFinalPositionInOrderWithoutADetailScreen() = runTest {
        val saved = mutableListOf<WatchProgress>()
        val recorder = AudioProgressRecorder(backgroundScope, StandardTestDispatcher(testScheduler)) { saved += it }
        val first = playbackState()
        recorder.record(first)
        recorder.record(first.copy(positionMs = 6_000L))
        runCurrent()
        val next = first.copy(currentTrackIndex = 1, positionMs = 0L)
        recorder.record(next)
        runCurrent()
        recorder.record(next.copy(positionMs = 2_000L), force = true)
        runCurrent()
        assertEquals(listOf("track:0", "track:1", "track:1"), saved.map { it.quality })
        assertEquals(listOf(5_000L, 0L, 2_000L), saved.map { it.positionMs })
        assertEquals("Work\nB", saved.last().title)
    }

    @Test
    fun slowWriteKeepsOnlyTheLatestPendingPositionForEachWork() = runTest {
        val releaseWrite = CompletableDeferred<Unit>()
        val saved = mutableListOf<WatchProgress>()
        val recorder = AudioProgressRecorder(backgroundScope, StandardTestDispatcher(testScheduler)) {
            releaseWrite.await()
            saved += it
        }
        val first = playbackState()
        recorder.record(first)
        runCurrent()
        recorder.record(first.copy(positionMs = 9_000L))
        recorder.record(first.copy(positionMs = 13_000L))
        recorder.record(first.copy(positionMs = 14_000L), force = true)
        recorder.record(first.copy(mediaId = "other", positionMs = 4_000L), force = true)
        releaseWrite.complete(Unit)
        runCurrent()

        assertEquals(listOf("w" to 5_000L, "w" to 14_000L, "other" to 4_000L), saved.map { it.mediaId to it.positionMs })
    }

    @Test
    fun sameTrackNameInDifferentFoldersRetainsOnlyTheDisplayPath() = runTest {
        val saved = mutableListOf<WatchProgress>()
        val recorder = AudioProgressRecorder(backgroundScope, StandardTestDispatcher(testScheduler)) { saved += it }
        val labels = listOf("夜间 · 01", "雨天 · 01", "https://example.test/file?private")
        labels.indices.forEach { recorder.record(playbackState().copy(trackLabels = labels, currentTrackIndex = it)); runCurrent() }
        assertEquals(listOf("Work\n夜间 · 01", "Work\n雨天 · 01", "Work"), saved.map { it.title })
    }

    private fun AudioProgressRecorder.record(state: AudioPlaybackState, force: Boolean = false) {
        val sample = AudioPlaybackSample(
            state.trackLabels.size, state.currentTrackIndex, state.positionMs, state.durationMs,
            Player.STATE_READY, state.isPlaying, state.isPlaying, force,
        )
        enqueue(state, project(state.siteId, state.mediaId, sample).history)
    }

    @Test
    fun nativeProjectionUsesStreamCountAndMatchesHistoryAcrossPlayerTransitions() {
        val previous = playbackState().copy(trackLabels = emptyList())
        val sample = AudioPlaybackSample(2, 0, 7_999L, 120_000L, Player.STATE_READY, true, true, false)
        fun check(input: AudioPlaybackSample): AudioTick {
            val local = input.local(previous)
            assertEquals(if (RustParsers.available) local else null, input.native(previous))
            return local
        }
        assertEquals(AudioHistoryAction.SKIP, check(sample).history)
        assertEquals(AudioHistoryAction.UPDATE, check(sample.copy(positionMs = 8_000L)).history)
        assertEquals(AudioHistoryAction.UPDATE, check(sample.copy(playing = false)).history)
        assertEquals(AudioHistoryAction.UPDATE, check(sample.copy(force = true)).history)
        assertEquals(AudioHistoryAction.UPDATE, check(sample.copy(positionMs = 119_000L)).history)
        assertEquals(AudioHistoryAction.COMPLETE, check(sample.copy(index = 5, positionMs = 114_000L)).history)
        assertEquals(AudioHistoryAction.UPDATE, check(sample.copy(index = 1, positionMs = 0L)).history)
        assertEquals(AudioHistoryAction.SKIP, check(sample.copy(positionMs = -1L, force = true)).history)
        assertEquals(0L, check(sample.copy(durationMs = Long.MIN_VALUE)).duration)
        val buffering = sample.copy(status = Player.STATE_BUFFERING, playing = false)
        assertEquals(500, check(buffering).pollMs)
        assertEquals(0, check(buffering.copy(playWhenReady = false)).pollMs)
        assertEquals(true, check(buffering.copy(status = Player.STATE_ENDED)).ended)
    }

    private fun playbackState() = AudioPlaybackState(
        siteId = SiteId.of("asmr100"), mediaId = "w", workUrl = "work", title = "Work", coverUrl = "",
        trackLabels = listOf("A", "B"), currentTrackIndex = 0, isPlaying = true, isBuffering = false,
        positionMs = 5_000L, durationMs = 120_000L, speed = 1f,
    )
}
