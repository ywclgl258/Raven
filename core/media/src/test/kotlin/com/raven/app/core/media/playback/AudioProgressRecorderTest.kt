package com.raven.app.core.media.playback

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

    private fun playbackState() = AudioPlaybackState(
        siteId = SiteId.of("asmr100"), mediaId = "w", workUrl = "work", title = "Work", coverUrl = "",
        trackLabels = listOf("A", "B"), currentTrackIndex = 0, isPlaying = true, isBuffering = false,
        positionMs = 5_000L, durationMs = 120_000L, speed = 1f,
    )
}
