package com.raven.app.feature.player

import com.raven.app.core.media.playback.decodeAudioEqualizerBands
import com.raven.app.core.media.playback.encodeAudioEqualizerBands
import com.raven.app.core.media.playback.parseAudioSubtitleLines
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioQueueEditingTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `reorder helpers remap the current index and clamp drag targets`() {
        assertEquals(1, remapAudioIndexAfterMove(current = 2, from = 1, to = 3))
        assertEquals(3, remapAudioIndexAfterMove(current = 2, from = 3, to = 1))
        assertEquals(4, remapAudioIndexAfterMove(current = 2, from = 2, to = 4))
        assertEquals(0, remapAudioIndexAfterMove(current = 0, from = 2, to = 1))
        assertEquals(4, resolveAudioReorderTarget(start = 2, offsetPx = 200f, rowHeightPx = 100, itemCount = 5))
        assertEquals(0, resolveAudioReorderTarget(start = 2, offsetPx = -900f, rowHeightPx = 100, itemCount = 5))
        assertEquals(0, resolveAudioReorderTarget(start = 0, offsetPx = 0f, rowHeightPx = 100, itemCount = 0))
    }

    @Test
    fun `equalizer bands round trip and invalid values fall back to flat`() {
        val bands = listOf(300, -200, 0, 150, -90)
        assertEquals(bands, decodeAudioEqualizerBands(encodeAudioEqualizerBands(bands)))
        assertEquals(List(5) { 0 }, decodeAudioEqualizerBands("[]"))
        assertEquals(List(5) { 0 }, decodeAudioEqualizerBands("not-json"))
        assertEquals(1200, decodeAudioEqualizerBands("[99999,0,0,0,0]").first())
    }

    @Test
    fun `lrc lyrics expose timestamped lines for the full screen page`() {
        val lines = parseAudioSubtitleLines(
            format = "lrc",
            document = "[00:01.00]第一句\n[00:03.50]第二句",
        )
        assertEquals(2, lines.size)
        assertEquals(1_000L, lines[0].startMs)
        assertEquals(3_500L, lines[0].endMs)
        assertEquals("第一句", lines[0].text)
        assertEquals("第二句", lines[1].text)
    }

    @Test
    fun `equalizer controls and track reorder update the view model state`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fake = FakeAudioWorkPlaybackPort()
        val detail = sampleDetail()
        val vm = createVm(harness, fake, detail)
        val collect = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setEqualizerEnabled(true)
        vm.setEqualizerBand(0, 600)
        advanceUntilIdle()
        assertTrue(fake.equalizerEnabled)
        assertEquals(600, fake.equalizerBands[0])
        assertEquals(600, vm.uiState.value.audioEqualizerBands[0])

        vm.movePlaybackTrack(0, 2)
        advanceUntilIdle()
        assertEquals(listOf("Track 2", "Track 3", "Track 1"), vm.uiState.value.tracks.map { it.title })
        assertTrue(fake.playCalls.isEmpty())
        collect.cancel()
    }

    @Test
    fun `shelf queue move and remove preserve the current item`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fake = FakeAudioWorkPlaybackPort()
        val detail = sampleDetail()
        val items = listOf(detail.item) + (1..2).map { index ->
            MediaItem(
                siteId = SiteId.R34V,
                id = "video-$index",
                url = "https://v/$index",
                kind = MediaKind.VIDEO,
                title = "Video $index",
            )
        }
        val session = harness.playbackQueueStore.start("Mixed", "shelf", items)
        val vm = createVm(harness, fake, detail, queueToken = session.token)
        val collect = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        harness.playbackQueueStore.move(session.token, from = 1, to = 2)
        val moved = harness.playbackQueueStore.snapshot()!!
        assertEquals("video-2", moved.items[1].id)
        assertEquals(0, moved.currentIndex)

        vm.removeQueueItem(2)
        assertEquals(2, harness.playbackQueueStore.snapshot()?.items?.size)
        vm.removeQueueItem(0)
        assertEquals(0, harness.playbackQueueStore.snapshot()?.currentIndex)
        assertEquals(2, harness.playbackQueueStore.snapshot()?.items?.size)
        collect.cancel()
    }

    private fun sampleDetail(): VideoDetail = VideoDetail(
        item = MediaItem(
            siteId = SiteId.of("audio_demo"),
            id = "RJ1",
            url = "https://audio.example/RJ1",
            kind = MediaKind.AUDIO,
            title = "Audio Work",
            author = AuthorRef(id = "c", name = "circle", role = "社团"),
        ),
        streams = listOf(
            VideoStream(quality = "mp3", label = "Track 1", url = "https://audio.example/1.mp3"),
            VideoStream(quality = "mp3", label = "Track 2", url = "https://audio.example/2.mp3"),
            VideoStream(quality = "mp3", label = "Track 3", url = "https://audio.example/3.mp3"),
        ),
    )

    private fun createVm(
        harness: PlayerTestHarness,
        fakeAudio: FakeAudioWorkPlaybackPort,
        detail: VideoDetail,
        queueToken: String? = null,
    ): AudioWorkViewModel {
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.of("audio_demo"), "AudioDemo"),
            detailHandler = { detail },
        )
        val route = RavenRoute.AudioWork(
            siteId = detail.item.siteId.value,
            mediaId = detail.item.id,
            url = detail.item.url,
            title = detail.item.title,
            queueToken = queueToken,
        )
        return AudioWorkViewModel(
            route = route,
            siteRegistry = SiteRegistry(listOf(plugin)),
            playbackPort = fakeAudio,
            dispatchers = harness.dispatchers,
            repositories = AudioWorkRepositories(
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                historyRepository = harness.historyRepository,
                mediaTagCacheRepository = harness.mediaTagCacheRepository,
                preferencesRepository = harness.preferencesRepository,
            ),
            clockMs = harness.clock,
            queueStore = harness.playbackQueueStore,
        )
    }
}
