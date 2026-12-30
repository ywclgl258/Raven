package com.raven.app.core.media.playback

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StreamSubtitle
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.withSourceId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StreamRefreshAndroidTest {
    @Test
    fun packagedCorePreservesSourceAndConsumesOnlyTheCurrentRefresh() = runBlocking {
        RustParsers.loadOrThrow()
        val previous = VideoStream(
            "1080p", "Élevé", "old", subtitles = listOf(StreamSubtitle("subtitle", "字幕", "vtt")),
        ).withSourceId("B")
        val changed = previous.copy(url = "fresh", subtitles = emptyList())
        val low = VideoStream("480p", "small", "low")
        val high = VideoStream("1080p", "Élevé", "high")
        assertEquals(high, StreamSelector.pick(listOf(low, high), "élevé", bandwidthKbps = 10))
        assertEquals(BufferPlanner.HIGH_BITRATE_PLAN, BufferPlanner.planFor(high, linkKbps = 1))

        val damaged = low.copy(label = "\uD800", bandwidthBps = 4_200_000L)
        assertEquals(BufferPlanner.HIGH_BITRATE_PLAN, BufferPlanner.planFor(damaged))
        assertEquals(null, StreamSelector.preferred(listOf(damaged), "480p"))

        val state = MutableStateFlow(
            PlayerEngineState(siteId = SiteId.HANIME1, mediaId = "playback", currentStream = previous),
        )
        val switched = mutableListOf<VideoStream>()
        val recovery = PlayerStreamRecovery(state, DefaultAppDispatchers(), { 1L }) { stream, preserve, _ ->
            assertTrue(preserve)
            switched += stream
        }
        assertFalse(recovery.refresh {
            state.value = state.value.copy(currentStream = low)
            listOf(changed)
        })
        assertFalse(state.value.hasRefreshedExpiredStream)
        assertTrue(switched.isEmpty())
        state.value = state.value.copy(currentStream = previous)
        val fresh = listOf(changed.withSourceId("A"), changed)
        assertTrue(recovery.refresh { fresh })
        assertEquals(listOf(changed.copy(subtitles = previous.subtitles)), switched)
        assertEquals(fresh, state.value.availableStreams)
        assertFalse(recovery.refresh { error("Duplicate refresh") })
        assertTrue(recovery.invalidateRefresh())
    }
}
