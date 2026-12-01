package com.raven.app.core.media.playback

import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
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
        val first = AudioPlaybackState(
            siteId = SiteId.of("asmr100"), mediaId = "w", workUrl = "work", title = "Work", coverUrl = "",
            trackLabels = listOf("A", "B"), currentTrackIndex = 0, isPlaying = true, isBuffering = false,
            positionMs = 5_000L, durationMs = 120_000L, speed = 1f,
        )
        recorder.record(first)
        recorder.record(first.copy(positionMs = 6_000L))
        val next = first.copy(currentTrackIndex = 1, positionMs = 0L)
        recorder.record(next)
        recorder.record(next.copy(positionMs = 2_000L), force = true)
        runCurrent()
        assertEquals(listOf("track:0", "track:1", "track:1"), saved.map { it.quality })
        assertEquals(listOf(5_000L, 0L, 2_000L), saved.map { it.positionMs })
    }
}
