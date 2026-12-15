package com.raven.app.feature.player

import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.PlaybackSourceState
import com.raven.app.core.sitespi.playbackSources
import com.raven.app.core.sitespi.withPlaybackSources
import com.raven.app.core.model.withSourceId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.VideoSource
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerStreamDiscoveryTest {
    @get:Rule val main = MainDispatcherRule()
    private val item = sampleVideoItem(id = "progressive")
    private val initial = listOf("A", "B").map { sampleStreams(it).first().withSourceId(it) }
    private val complete = listOf(sampleStreams("C").first().withSourceId("C")) + initial
    private val fresh = listOf(sampleStreams("fresh").first().withSourceId("A"))
    private val resume = CompletableDeferred<Unit>()
    private val finished = CompletableDeferred<Unit>()

    private fun open(): PlayerViewModel {
        val plugin = object : SitePlugin {
            override val descriptor = sampleVideoDescriptor(SiteId.R34V)
            override val videoSource = object : VideoSource {
                override suspend fun loadVideoDetail(url: String) = VideoDetail(item, streams = fresh)

                override fun playbackDetails(url: String) = flow {
                    if (url != item.url) {
                        emit(VideoDetail(sampleVideoItem(id = "next"), streams = fresh))
                        return@flow
                    }
                    try {
                        emit(VideoDetail(item, streams = initial))
                        resume.await()
                        emit(VideoDetail(item, streams = complete))
                        throw IOException("last mirror failed")
                    } finally {
                        finished.complete(Unit)
                    }
                }
            }
        }
        return PlayerTestHarness(main.dispatcher).createViewModel(
            SiteRegistry(listOf(plugin)), PlayerLaunchArgs(item.siteId, item.id, item.url),
        )
    }

    @Test
    fun lateResultsPreserveManualSelectionPositionAndPauseEvenOnPartialFailure() = runTest {
        val vm = open()
        runCurrent()
        val port = vm.playback as FakePlayerPlaybackPort
        assertEquals(initial, port.state.value.availableStreams)
        assertFalse(vm.localState.value.ui.isLoadingDetail)
        vm.settings.selectStream(initial.last(), saveAsSiteDefault = false)
        port.seekTo(42_000L)
        port.pause()
        resume.complete(Unit)
        runCurrent()
        assertEquals(complete, vm.localState.value.ui.detail?.streams)
        assertNull(vm.localState.value.ui.loadError)
        assertEquals(complete, port.state.value.availableStreams)
        assertEquals(initial.last(), port.state.value.currentStream)
        assertFalse(port.state.value.isPlaying)
        assertEquals(42_000L, port.state.value.positionMs)
        assertEquals(1, port.onlineLoads.size)
    }

    @Test
    fun retryOnlyFailedSourceWithoutChangingChosenStreamOrPlayback() = runTest {
        val retried = mutableListOf<String>()
        val states = mapOf(
            "A" to PlaybackSourceState.READY, "B" to PlaybackSourceState.READY,
            "C" to PlaybackSourceState.FAILED, "D" to PlaybackSourceState.REGION_RESTRICTED,
        )
        val plugin = object : SitePlugin {
            override val descriptor = sampleVideoDescriptor(item.siteId)
            override val videoSource = object : VideoSource {
                override suspend fun loadVideoDetail(url: String) = VideoDetail(item, streams = initial).withPlaybackSources(states)
                override suspend fun retryPlaybackSource(url: String, sourceId: String): VideoDetail {
                    retried += sourceId
                    resume.await()
                    return VideoDetail(item, streams = complete)
                }
            }
        }
        val vm = PlayerTestHarness(main.dispatcher).createViewModel(
            SiteRegistry(listOf(plugin)), PlayerLaunchArgs(item.siteId, item.id, item.url),
        )
        runCurrent()
        val port = vm.playback as FakePlayerPlaybackPort
        vm.settings.selectStream(initial.last(), saveAsSiteDefault = false)
        port.seekTo(21_000L)
        port.pause()
        listOf("A", "D", "C", "C").forEach(vm.mediaLoader::retryPlaybackSource)
        runCurrent()
        assertEquals(listOf("C"), retried)
        assertEquals(PlaybackSourceState.CHECKING, vm.localState.value.ui.detail?.playbackSources?.get("C"))
        resume.complete(Unit)
        runCurrent()
        assertEquals(PlaybackSourceState.READY, vm.localState.value.ui.detail?.playbackSources?.get("C"))
        assertEquals(initial + complete.first(), port.state.value.availableStreams)
        assertEquals(initial.last(), port.state.value.currentStream)
        assertFalse(port.state.value.isPlaying)
        assertEquals(21_000L, port.state.value.positionMs)
        assertEquals(1, port.onlineLoads.size)
    }

    @Test
    fun relationChipsDistinguishEqualLabelsAndRequireARealLink() {
        val tag = TagRef("sample", "冬", "series", "https://example.test/series/sample")
        assertEquals("系列 · 冬", playerRelationLabel(tag, "冬"))
        assertEquals("厂牌 · 冬", playerRelationLabel(tag.copy(namespace = "label"), "冬"))
        assertEquals("片商 · 冬", playerRelationLabel(tag.copy(namespace = "maker"), "冬"))
        assertEquals("冬", playerRelationLabel(tag.copy(url = ""), "冬"))
    }

    @Test
    fun discoveryCannotReplaceRefreshedUrls() = runTest {
        val vm = open()
        runCurrent()
        vm.mediaLoader.triggerExpiredStreamRefresh(requireNotNull(vm.activeTarget.value))
        runCurrent()
        resume.complete(Unit)
        runCurrent()
        assertEquals(fresh, vm.playback.state.value.availableStreams)
        assertEquals(fresh, vm.localState.value.ui.detail?.streams)
    }

    @Test
    fun openingAnotherItemCancelsThePreviousDiscovery() = runTest {
        val vm = open()
        runCurrent()
        val next = sampleVideoItem(id = "next")
        vm.open(PlayerLaunchArgs(next.siteId, next.id, next.url))
        runCurrent()
        assertTrue(finished.isCompleted)
        assertEquals(next, vm.localState.value.ui.detail?.item)
        assertEquals(fresh, vm.playback.state.value.availableStreams)
    }
}
