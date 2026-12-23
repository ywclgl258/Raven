package com.raven.app.core.media.playback

import com.raven.app.core.common.CustomAppDispatchers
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

        generation++
        staleResponse.complete(listOf(stream("stale")))
        testScheduler.runCurrent()
        assertFalse(result.await())
        assertTrue(switched.isEmpty())
        assertEquals(listOf(stream("original")), state.value.availableStreams)
    }

    @Test
    fun media_range_uses_rust() {
        val rangeRequest = Request.Builder()
            .url("https://cdn.example.test/video.mp4")
            .header("Range", "bytes=0-11")
            .build()

        val tagged = MediaTransportDataSourceFactory.tagMediaRequest(
            request = rangeRequest,
            resolvedSiteId = SiteId.ASMR100,
            isCast = false,
            signedOriginCheck = { false },
        )
        val requestTag = requireNotNull(tagged.tag(SiteRequestTag::class.java))
        assertEquals(SiteRequestKind.MEDIA, requestTag.siteRequest?.kind)
        assertEquals(0, requireNotNull(tagged.tag(NativePublicRead::class.java)).limit)

        val cast = MediaTransportDataSourceFactory.tagMediaRequest(
            request = rangeRequest,
            resolvedSiteId = SiteId.ASMR100,
            isCast = true,
            signedOriginCheck = { false },
        )
        assertNull(cast.tag(NativePublicRead::class.java))

        val signed = MediaTransportDataSourceFactory.tagMediaRequest(
            request = rangeRequest,
            resolvedSiteId = SiteId.ASMR100,
            isCast = false,
            signedOriginCheck = { true },
        )
        assertNull(signed.tag(NativePublicRead::class.java))
    }

    private companion object {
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
