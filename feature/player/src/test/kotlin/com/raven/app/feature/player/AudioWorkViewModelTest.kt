package com.raven.app.feature.player

import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.media.playback.isLocalAudioFile
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioWorkViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val testAudioSite = SiteId.of("audio_demo")

    private fun sampleAudioDetail(
        id: String = "RJ01234567",
        streams: List<VideoStream> = listOf(
            VideoStream(quality = "mp3", label = "SE有 · 01_Intro.mp3", url = "https://audio.example/1.mp3"),
            VideoStream(quality = "mp3", label = "SE有 · 02_Whisper.mp3", url = "https://audio.example/2.mp3"),
            VideoStream(quality = "flac", label = "SE無 · 01_Intro.flac", url = "https://audio.example/3.flac"),
        ),
    ): VideoDetail = VideoDetail(
        item = MediaItem(
            siteId = testAudioSite,
            id = id,
            url = "https://audio.example/work/$id",
            kind = MediaKind.AUDIO,
            title = "Midnight Whisper",
            coverUrl = "https://audio.example/cover/$id.jpg",
            durationSeconds = 3600,
            rating = 4.85f,
            views = 12_500L,
            dateLabel = "2026-10-01",
            author = AuthorRef(id = "circle-1", name = "Starlight Circle", role = "社团"),
            tags = listOf(TagRef(slug = "whisper", label = "耳语")),
        ),
        streams = streams,
        tags = listOf(TagRef(slug = "whisper", label = "耳语")),
        authors = listOf(
            AuthorRef(id = "va-1", name = "Alice", role = "CV"),
            AuthorRef(id = "va-2", name = "Bob", role = "CV"),
        ),
    )

    private fun createVm(
        harness: PlayerTestHarness,
        fakeAudio: AudioWorkPlaybackPort,
        detail: VideoDetail = sampleAudioDetail(),
        queueToken: String? = null,
    ): AudioWorkViewModel {
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(testAudioSite, "AudioDemo"),
            detailHandler = { detail },
        )
        val route = RavenRoute.AudioWork(
            siteId = testAudioSite.value,
            mediaId = detail.item.id,
            url = detail.item.url,
            title = detail.item.title,
            coverUrl = detail.item.coverUrl,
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

    @Test
    fun mixedQueueAudioRetainsItsTokenAndAdvancesExactlyOnceAfterSuccessfulHandoff() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val audio = sampleAudioDetail().item
        val next = sampleVideoItem(SiteId.R34V, "video")
        val session = harness.playbackQueueStore.start("Mixed", "shelf", listOf(audio, next))
        val vm = createVm(harness, fakeAudio, queueToken = session.token)
        val collect = launch { vm.uiState.collect {} }
        advanceUntilIdle()
        vm.playPrimaryAction()
        advanceUntilIdle()
        assertEquals(session.token, fakeAudio.playCalls.single().queueToken)

        vm.advanceQueue { _, _ -> error("handoff failed") }
        assertEquals(audio, harness.playbackQueueStore.snapshot()?.currentItem)
        assertEquals(0, fakeAudio.stopCalls)
        val opened = mutableListOf<Pair<MediaItem, String>>()
        vm.advanceQueue { item, token -> opened += item to token }
        vm.advanceQueue { item, token -> opened += item to token }
        assertEquals(listOf(next to session.token), opened)
        assertEquals(next, harness.playbackQueueStore.snapshot()?.currentItem)
        assertEquals(1, fakeAudio.stopCalls)
        collect.cancel()
    }

    @Test
    fun shuffleOffersRandomOrderWithoutMutatingOriginalQueueAndSeekStepIsForwarded() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val vm = createVm(harness, fakeAudio)
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.toggleShuffle()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.shuffleMode)
        assertTrue(fakeAudio.shuffleMode.value)

        vm.playPrimaryAction()
        advanceUntilIdle()
        vm.skipToNextTrack()
        advanceUntilIdle()
        assertEquals(listOf(true), fakeAudio.seekNextCalls)

        vm.setSeekStepSeconds(30)
        advanceUntilIdle()
        assertEquals(listOf(30), fakeAudio.seekStepCalls)

        vm.toggleShuffle()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.shuffleMode)
        collectUi.cancel()
    }

    @Test
    fun shuffledQueueIndexIsDeterministicAndNeverReturnsTheCurrentItem() {
        val first = shuffledQueueIndex(itemCount = 5, currentIndex = 2, seed = 42)
        assertNotNull(first)
        assertTrue(first != 2)
        assertEquals(first, shuffledQueueIndex(itemCount = 5, currentIndex = 2, seed = 42))
        assertNull(shuffledQueueIndex(itemCount = 1, currentIndex = 0, seed = 42))
        assertNull(shuffledQueueIndex(itemCount = 3, currentIndex = 7, seed = 42))
    }

    @Test
    fun enteringAudioWorkOpensReadyWithoutAutoPlayAndStartsOnlyOnExplicitPlayOrTrackSelection() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val vm = createVm(harness, fakeAudio)

        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Ready to browse tracks & folders with zero auto-play
        val ready = vm.uiState.value
        assertFalse(ready.isLoading)
        assertNull(ready.loadError)
        assertEquals(3, ready.tracks.size)
        assertEquals(listOf("SE有", "SE無"), ready.trackFolders)
        assertFalse(ready.isLoadedWorkActive)
        assertEquals(-1, ready.activeTrackIndex)
        assertTrue("Entering an audio work must never auto-play", fakeAudio.playCalls.isEmpty())

        // Explicit track tap starts playback at that exact track
        vm.selectTrack(2)
        advanceUntilIdle()
        assertEquals(1, fakeAudio.playCalls.size)
        assertEquals(2, fakeAudio.playCalls.single().startTrackIndex)
        assertEquals(0L, fakeAudio.playCalls.single().startPositionMs)
        assertTrue(vm.uiState.value.isLoadedWorkActive)
        assertEquals(2, vm.uiState.value.activeTrackIndex)
        assertTrue(vm.uiState.value.playback?.isPlaying == true)

        // Primary action toggles pause when already active
        vm.playPrimaryAction()
        advanceUntilIdle()
        assertEquals(1, fakeAudio.toggleCalls)
        assertFalse(vm.uiState.value.playback?.isPlaying == true)

        // Selecting another track while paused seeks and resumes
        vm.selectTrack(0)
        advanceUntilIdle()
        assertEquals(listOf(0), fakeAudio.seekTrackCalls)
        assertEquals(1, fakeAudio.resumeCalls)
        assertTrue(vm.uiState.value.playback?.isPlaying == true)

        collectUi.cancel()
    }

    @Test
    fun enteringAudioWorkWithSavedProgressDoesNotAutoPlayAndPrimaryPlayResumesWhileRestartStartsAtZero() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        harness.historyRepository.saveWatchProgress(
            WatchProgress(
                siteId = testAudioSite,
                mediaId = "RJ01234567",
                url = "https://audio.example/work/RJ01234567",
                title = "Midnight Whisper",
                positionMs = 65_000L,
                durationMs = 180_000L,
                updatedAt = harness.nowMs,
                quality = "track:1",
            ),
        )
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val vm = createVm(harness, fakeAudio)

        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Loaded saved resume hint without auto-playing
        assertTrue(fakeAudio.playCalls.isEmpty())
        val savedResume = vm.uiState.value.savedResume
        assertNotNull(savedResume)
        assertEquals(1, savedResume!!.trackIndex)
        assertEquals(65_000L, savedResume.positionMs)
        assertEquals(1, vm.uiState.value.previewTrackIndex)

        // Primary Play CTA resumes from saved track & position
        vm.playPrimaryAction()
        advanceUntilIdle()
        assertEquals(1, fakeAudio.playCalls.size)
        assertEquals(1, fakeAudio.playCalls.last().startTrackIndex)
        assertEquals(65_000L, fakeAudio.playCalls.last().startPositionMs)

        // Restart from beginning explicitly starts at track 0, position 0
        vm.restartFromBeginning()
        advanceUntilIdle()
        assertEquals(2, fakeAudio.playCalls.size)
        assertEquals(0, fakeAudio.playCalls.last().startTrackIndex)
        assertEquals(0L, fakeAudio.playCalls.last().startPositionMs)

        harness.historyRepository.clearWatchProgress(testAudioSite)
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.savedResume)

        collectUi.cancel()
    }

    @Test
    fun savedFolderWinsOverTheOldIndexAndAMissingTrackCannotStartAnotherRecording() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val streams = listOf("B", "A").map { folder ->
            VideoStream("mp3", "$folder · 01.mp3", "https://audio.example/$folder/01.mp3")
        }
        val detail = sampleAudioDetail(streams = streams)
        val saved = WatchProgress(
            siteId = testAudioSite, mediaId = detail.item.id, url = detail.item.url,
            title = "${detail.item.title}\nB · 01.mp3", positionMs = 36_000L, durationMs = 90_000L,
            quality = "track:1", updatedAt = harness.nowMs,
        )
        harness.historyRepository.saveWatchProgress(saved)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val vm = createVm(harness, fakeAudio, detail)
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()
        assertTrue(fakeAudio.playCalls.isEmpty())
        assertEquals(AudioResumeTarget(0, 36_000L), vm.uiState.value.savedResume)
        vm.movePlaybackTrack(0, 1)
        advanceUntilIdle()
        assertEquals(AudioResumeTarget(1, 36_000L), vm.uiState.value.savedResume)
        assertTrue(fakeAudio.playCalls.isEmpty())
        vm.playPrimaryAction()
        advanceUntilIdle()
        assertEquals(1, fakeAudio.playCalls.single().startTrackIndex)
        assertEquals("B · 01.mp3", fakeAudio.playCalls.single().streams[1].label)
        assertEquals(36_000L, fakeAudio.playCalls.single().startPositionMs)
        harness.historyRepository.saveWatchProgress(saved.copy(title = "Work\nRemoved · 01.mp3"))
        advanceUntilIdle()
        assertNull(vm.uiState.value.savedResume)
        assertNull(AudioWorkViewModel.resolveAudioResumeTarget(saved, streams.take(1) + streams.first()))
        assertNull(AudioWorkViewModel.resolveAudioResumeTarget(saved.copy(title = "Legacy"), streams.take(1)))
        assertNull(AudioWorkViewModel.resolveAudioResumeTarget(saved.copy(completed = true), streams))
        collectUi.cancel()
    }

    @Test
    fun completedDownloadOnOpenDetailUsesLocalFilesWithoutAutoplayAndKeepsEditedOrder() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val detail = sampleAudioDetail(
            streams = listOf(
                VideoStream("mp3", "Disc · Intro.mp3 [字幕] (01:30)", "https://audio.example/1.mp3"),
                VideoStream("mp3", "Disc · Main.mp3", "https://audio.example/2.mp3"),
                VideoStream("mp3", "Disc · Intro.mp3 [字幕] (01:30)", "https://audio.example/3.mp3"),
            ),
        )
        val vm = createVm(harness, fakeAudio, detail)
        val collector = launch { vm.uiState.collect {} }
        advanceUntilIdle()
        vm.movePlaybackTrack(2, 0)
        advanceUntilIdle()
        val download = DownloadItem(
            id = "audio", siteId = testAudioSite, mediaId = detail.item.id, url = detail.item.url,
            title = detail.item.title, kind = DownloadKind.AUDIO, status = DownloadStatus.COMPLETED,
        )
        val local = detail.streams.mapIndexed { index, stream ->
            stream.copy(label = stream.label.substringBeforeLast('.'), url = "file:///tracks/$index.mp3")
        }
        vm.applyAudioDownload(download, local)
        advanceUntilIdle()
        assertEquals(download, vm.uiState.value.completedDownload)
        assertTrue(fakeAudio.playCalls.isEmpty())
        vm.selectTrack(1)
        advanceUntilIdle()
        val playback = fakeAudio.playCalls.single()
        assertEquals(listOf(local[2], local[0], local[1]), playback.streams)
        assertEquals(1, playback.startTrackIndex)
        assertTrue(playback.streams.all { it.isLocalAudioFile })

        fakeAudio.stop()
        vm.applyAudioDownload(null, emptyList())
        advanceUntilIdle()
        assertNull(vm.uiState.value.completedDownload)
        assertEquals(detail.streams, vm.uiState.value.playbackStreams)
        collector.cancel()
    }

    @Test
    fun activeOnlinePlaybackKeepsPlayingUntilUserChoosesAnotherDownloadedTrack() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val detail = sampleAudioDetail()
        val vm = createVm(harness, fakeAudio, detail)
        val collector = launch { vm.uiState.collect {} }
        advanceUntilIdle()
        vm.playPrimaryAction()
        advanceUntilIdle()
        val download = DownloadItem(
            id = "audio", siteId = testAudioSite, mediaId = detail.item.id, url = detail.item.url,
            title = detail.item.title, kind = DownloadKind.AUDIO, status = DownloadStatus.COMPLETED,
        )
        val local = detail.streams.mapIndexed { index, stream -> stream.copy(url = "file:///tracks/$index.mp3") }
        vm.applyAudioDownload(download, local)
        advanceUntilIdle()
        assertEquals(detail.streams, fakeAudio.playCalls.single().streams)
        assertEquals(0, fakeAudio.stopCalls)
        vm.selectTrack(2)
        advanceUntilIdle()
        assertEquals(local, fakeAudio.playCalls.last().streams)
        assertEquals(2, fakeAudio.playCalls.last().startTrackIndex)
        assertTrue(fakeAudio.seekTrackCalls.isEmpty())
        collector.cancel()
    }

    @Test
    fun removingAudioStopsOnlyTheMatchingOfflineSession() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val vm = createVm(harness, fakeAudio)
        val collector = launch { vm.uiState.collect {} }
        advanceUntilIdle()
        vm.playPrimaryAction()
        advanceUntilIdle()
        val state = vm.uiState.value
        val playback = requireNotNull(fakeAudio.state.value)
        val stream = state.playbackStreams.first()
        assertFalse(state.usesDownloadedAudio(playback.copy(isOffline = stream.isLocalAudioFile)))
        val downloaded = playback.copy(isOffline = stream.copy(url = "file:///audio/track.mp3").isLocalAudioFile)
        assertTrue(state.usesDownloadedAudio(downloaded))
        assertFalse(state.usesDownloadedAudio(downloaded.copy(mediaId = "other")))
        assertFalse(state.usesDownloadedAudio(null))
        collector.cancel()
    }

    @Test
    fun enteringAnotherAudioWorkDoesNotInterruptCurrentlyPlayingBackgroundWork() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val existingPlayback = AudioPlaybackState(
            siteId = testAudioSite,
            mediaId = "RJ99999999",
            workUrl = "https://audio.example/work/RJ99999999",
            title = "Other Playing Work",
            coverUrl = "",
            trackLabels = listOf("Other Track 1"),
            currentTrackIndex = 0,
            isPlaying = true,
            isBuffering = false,
            positionMs = 30_000L,
            durationMs = 120_000L,
            speed = 1.0f,
        )
        val fakeAudio = FakeAudioWorkPlaybackPort(initialState = existingPlayback)
        val vm = createVm(harness, fakeAudio)

        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Browsing this work must NOT hijack the background playing work
        assertTrue(fakeAudio.playCalls.isEmpty())
        assertTrue(vm.uiState.value.hasOtherActiveAudio)
        assertFalse(vm.uiState.value.isLoadedWorkActive)
        assertEquals("RJ99999999", fakeAudio.state.value?.mediaId)

        // Explicit play takes over for this work
        vm.playPrimaryAction()
        advanceUntilIdle()
        assertEquals(1, fakeAudio.playCalls.size)
        assertEquals("RJ01234567", fakeAudio.state.value?.mediaId)
        assertTrue(vm.uiState.value.isLoadedWorkActive)
        assertFalse(vm.uiState.value.hasOtherActiveAudio)

        collectUi.cancel()
    }

    @Test
    fun repeatModeSleepTimerPrePlaySpeedTrackWrapAndErrorRetryWorkCleanly() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val vm = createVm(harness, fakeAudio)
        val messages = mutableListOf<String>()
        val collectMsg = launch { vm.messages.collect { messages += it } }
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Pre-play speed selection is reflected immediately and applied when playback starts
        vm.setSpeed(0.85f)
        advanceUntilIdle()
        assertEquals(0.85f, vm.uiState.value.effectiveSpeed, 0.001f)
        assertTrue(fakeAudio.playCalls.isEmpty())

        // Sleep timer works even before starting playback
        vm.setSleepTimerMinutes(0) // invalid
        advanceUntilIdle()
        assertFalse(vm.uiState.value.sleepTimer.isActive)

        vm.setSleepTimerMinutes(30)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.sleepTimer.isActive)
        assertEquals(30, vm.uiState.value.sleepTimer.durationMinutes)

        vm.setSleepAfterCurrentTrack()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.sleepTimer.stopAfterCurrentTrack)
        assertEquals("本轨后停", vm.uiState.value.sleepTimer.formattedRemaining)

        vm.cancelSleepTimer()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.sleepTimer.isActive)

        // Repeat mode cycles cleanly
        assertEquals(AudioRepeatMode.SEQUENTIAL, vm.uiState.value.repeatMode)
        vm.cycleRepeatMode()
        advanceUntilIdle()
        assertEquals(AudioRepeatMode.REPEAT_ALL, vm.uiState.value.repeatMode)
        vm.cycleRepeatMode()
        advanceUntilIdle()
        assertEquals(AudioRepeatMode.REPEAT_ONE, vm.uiState.value.repeatMode)
        vm.cycleRepeatMode()
        advanceUntilIdle()
        assertEquals(AudioRepeatMode.SEQUENTIAL, vm.uiState.value.repeatMode)

        // Start playback -> honors pre-selected 0.85x speed
        vm.playPrimaryAction()
        advanceUntilIdle()
        assertEquals(0.85f, fakeAudio.state.value?.speed ?: 0f, 0.001f)

        // In SEQUENTIAL mode at track 0, skipToPreviousTrack is a no-op
        vm.skipToPreviousTrack()
        advanceUntilIdle()
        assertTrue(fakeAudio.seekTrackCalls.isEmpty())

        // In REPEAT_ALL mode at track 0, skipToPreviousTrack wraps to last track (index 2)
        vm.setRepeatMode(AudioRepeatMode.REPEAT_ALL)
        advanceUntilIdle()
        vm.skipToPreviousTrack()
        advanceUntilIdle()
        assertEquals(listOf(2), fakeAudio.seekTrackCalls)

        // And skipToNextTrack at last track wraps back to index 0
        vm.skipToNextTrack()
        advanceUntilIdle()
        assertEquals(listOf(2, 0), fakeAudio.seekTrackCalls)

        // Error recovery via retryPlayback clears error and restarts at current position
        fakeAudio.emitProgress(trackIndex = 0, positionMs = 25_000L, durationMs = 180_000L)
        fakeAudio.emitError("网络中断")
        advanceUntilIdle()
        vm.playPrimaryAction() // active + errorMessage -> triggers retryPlayback
        advanceUntilIdle()
        assertEquals(1, fakeAudio.clearErrorCalls)
        assertEquals(2, fakeAudio.playCalls.size)
        assertEquals(25_000L, fakeAudio.playCalls.last().startPositionMs)

        // Stop playback keeps the persisted speed instead of resetting to 1x
        vm.stopPlayback()
        advanceUntilIdle()
        assertEquals(1, fakeAudio.stopCalls)
        assertFalse(vm.uiState.value.isLoadedWorkActive)
        assertEquals(0.85f, vm.uiState.value.effectiveSpeed, 0.001f)
        assertTrue(messages.any { it.contains("已停止音声播放") })

        collectMsg.cancel()
        collectUi.cancel()
    }

    @Test
    fun structuralUiStateIgnoresProgressTicksWhilePlaybackProgressEmitsAndDurationPreserved() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val vm = createVm(harness, fakeAudio)
        val structuralStates = mutableListOf<AudioWorkUiState>()
        val progressSnapshots = mutableListOf<AudioProgressSnapshot>()
        val collectStructural = launch { vm.structuralUiState.collect { structuralStates += it } }
        val collectProgress = launch { vm.playbackProgress.collect { progressSnapshots += it } }
        advanceUntilIdle()

        vm.playPrimaryAction()
        advanceUntilIdle()
        val baselineCount = structuralStates.size

        fakeAudio.emitProgress(trackIndex = 0, positionMs = 12_000L, durationMs = 180_000L)
        advanceUntilIdle()
        fakeAudio.emitProgress(trackIndex = 0, positionMs = 13_000L, durationMs = 180_000L)
        advanceUntilIdle()
        fakeAudio.emitProgress(trackIndex = 0, positionMs = 14_000L, durationMs = 180_000L)
        advanceUntilIdle()

        // Same duration & metadata across position ticks must not re-emit structuralUiState
        val ticksAfterFirstDuration = structuralStates.drop(baselineCount)
        assertTrue(ticksAfterFirstDuration.size <= 1)
        assertEquals(0L, vm.structuralUiState.value.playback?.positionMs)
        assertEquals(180_000L, vm.structuralUiState.value.playback?.durationMs)
        assertEquals(AudioProgressSnapshot(positionMs = 14_000L, durationMs = 180_000L), progressSnapshots.last())

        collectStructural.cancel()
        collectProgress.cancel()
    }

    @Test
    fun structuralUiStateIgnoresSleepTimerCountdownTicksWhileLiveFlowsUpdate() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        val liveSleepTimer = kotlinx.coroutines.flow.MutableStateFlow(
            AudioSleepTimerState(remainingMs = 120_000L, durationMinutes = 2),
        )
        val port = object : AudioWorkPlaybackPort by fakeAudio {
            override val sleepTimer: kotlinx.coroutines.flow.StateFlow<AudioSleepTimerState> = liveSleepTimer
        }
        val vm = createVm(harness, port)
        val structuralStates = mutableListOf<AudioWorkUiState>()
        val collectStructural = launch { vm.structuralUiState.collect { structuralStates += it } }
        val collectSleep = launch { vm.sleepTimerState.collect {} }
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()
        val baselineCount = structuralStates.size

        liveSleepTimer.value = AudioSleepTimerState(remainingMs = 119_500L, durationMinutes = 2)
        advanceUntilIdle()
        liveSleepTimer.value = AudioSleepTimerState(remainingMs = 119_000L, durationMinutes = 2)
        advanceUntilIdle()

        assertEquals(baselineCount, structuralStates.size)
        assertEquals(0L, vm.structuralUiState.value.sleepTimer.remainingMs)
        assertEquals(119_000L, vm.sleepTimerState.value.remainingMs)
        assertEquals(119_000L, vm.uiState.value.sleepTimer.remainingMs)

        collectStructural.cancel()
        collectSleep.cancel()
        collectUi.cancel()
    }

    @Test
    fun incognitoCheckFailsClosedAndSkipsTagCachingWhenSettingsReadFails() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        var failReads = false
        val togglingDataStore = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            override val data = kotlinx.coroutines.flow.flow {
                if (failReads) throw IllegalStateException("settings unavailable")
                emit(androidx.datastore.preferences.core.emptyPreferences())
            }
            override suspend fun updateData(
                transform: suspend (t: androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences,
            ) = transform(androidx.datastore.preferences.core.emptyPreferences())
        }
        val prefsRepo = com.raven.app.core.database.repository.PreferencesRepository(
            com.raven.app.core.database.datastore.SettingsDataStore(togglingDataStore),
            harness.playbackPrefsDao,
            harness.readerPrefsDao,
        )
        val detail = sampleAudioDetail(id = "RJ_FAIL_CLOSED")
        var currentDetail = detail.copy(
            tags = emptyList(),
            item = detail.item.copy(tags = emptyList()),
        )
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(testAudioSite, "AudioDemo"),
            detailHandler = { currentDetail },
        )
        val vm = AudioWorkViewModel(
            route = RavenRoute.AudioWork(
                siteId = testAudioSite.value,
                mediaId = detail.item.id,
                url = detail.item.url,
                title = detail.item.title,
                coverUrl = detail.item.coverUrl,
            ),
            siteRegistry = SiteRegistry(listOf(plugin)),
            playbackPort = FakeAudioWorkPlaybackPort(),
            dispatchers = harness.dispatchers,
            repositories = AudioWorkRepositories(
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                historyRepository = harness.historyRepository,
                mediaTagCacheRepository = harness.mediaTagCacheRepository,
                preferencesRepository = prefsRepo,
            ),
            clockMs = harness.clock,
            queueStore = harness.playbackQueueStore,
        )
        advanceUntilIdle()

        currentDetail = detail
        failReads = true
        vm.reload()
        advanceUntilIdle()
        assertTrue(
            "Tag cache must not be written when incognito setting read fails",
            harness.mediaTagCacheRepository.getTags(testAudioSite, detail.item.id).isEmpty(),
        )

        failReads = false
        vm.reload()
        advanceUntilIdle()
        assertEquals(
            listOf("whisper"),
            harness.mediaTagCacheRepository.getTags(testAudioSite, detail.item.id).map { it.slug },
        )
    }
}
