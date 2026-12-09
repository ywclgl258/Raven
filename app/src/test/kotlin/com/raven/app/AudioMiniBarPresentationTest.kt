package com.raven.app

import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Test

/** Verifies the audio snapshot to mini-bar projection, including the progress-ratio guards. */
class AudioMiniBarPresentationTest {

    private fun state(
        positionMs: Long = 30_000L,
        durationMs: Long = 120_000L,
    ) = AudioPlaybackState(
        siteId = SiteId.ASMR100,
        mediaId = "RJ100",
        workUrl = "https://asmr.one/work/RJ100",
        title = "夜の朗読",
        coverUrl = "https://cdn.example.org/cover.jpg",
        trackLabels = listOf("第一話", "第二話"),
        currentTrackIndex = 1,
        isPlaying = true,
        isBuffering = false,
        positionMs = positionMs,
        durationMs = durationMs,
        speed = 1f,
        repeatMode = AudioRepeatMode.REPEAT_ALL,
        queueToken = "queue-token",
    )

    @Test
    fun playbackSnapshotProjectsEveryFieldAndRatio() {
        val presentation = state().toMiniBarPresentation()

        assertEquals(SiteId.ASMR100, presentation.siteId)
        assertEquals("RJ100", presentation.mediaId)
        assertEquals("https://asmr.one/work/RJ100", presentation.workUrl)
        assertEquals("夜の朗読", presentation.title)
        assertEquals("https://cdn.example.org/cover.jpg", presentation.coverUrl)
        assertEquals(true, presentation.isPlaying)
        assertEquals(false, presentation.isBuffering)
        assertEquals("queue-token", presentation.queueToken)
        assertEquals(0.25f, presentation.progress, 0.0001f)
    }

    @Test
    fun progressRatioIsClampedAndZeroDurationFallsBackToZero() {
        assertEquals(1f, state(positionMs = 500_000L).toMiniBarPresentation().progress, 0.0001f)
        assertEquals(0f, state(positionMs = -5_000L).toMiniBarPresentation().progress, 0.0001f)
        assertEquals(0f, state(durationMs = 0L).toMiniBarPresentation().progress, 0.0001f)
        assertEquals(0f, state(positionMs = 0L, durationMs = -1L).toMiniBarPresentation().progress, 0.0001f)
    }
}
