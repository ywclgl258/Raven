package com.raven.app.feature.player

import app.cash.turbine.test
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.media.playback.AudioWorkPlayback
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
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
class PlayerUpgradesAndAudioWorkTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // ---- 1. P0-15: In-place switch state isolation ----

    @Test
    fun inPlaceSwitchIsolatesOldEngineErrorEndedOfflineAndBlocksStaleExpiredRefresh() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val secondLoadGate = CompletableDeferred<VideoDetail>()
        val r34vPlugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.R34V, "Rule34Video"),
            detailHandler = { url ->
                val id = url.substringAfterLast('/')
                if (id == "video-b") {
                    secondLoadGate.await()
                } else {
                    VideoDetail(
                        item = sampleVideoItem(SiteId.R34V, id, title = "Video $id"),
                        streams = sampleStreams(id),
                    )
                }
            },
        )
        val registry = SiteRegistry(listOf(r34vPlugin))

        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "video-a", "https://r34v.example/video/video-a"),
        )
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Put video-a into an ended + error state
        harness.playbackPort.simulateEnded()
        harness.playbackPort.simulateError("旧视频播放出错", code = 2004)
        advanceUntilIdle()
        val refreshCountBeforeSwitch = r34vPlugin.refreshRequests.size

        // Switch in-place to video-b while its detail request is still suspended
        vm.open(
            PlayerLaunchArgs(SiteId.R34V, "video-b", "https://r34v.example/video/video-b", title = "Video B"),
            forceReload = true,
        )
        advanceUntilIdle()

        val duringLoad = vm.uiState.value
        assertEquals("video-b", duringLoad.mediaId)
        assertTrue(duringLoad.isLoadingDetail)
        // P0-15: All engine fields must be gated to zero/null while engine still belongs to video-a
        assertFalse(duringLoad.isInitialized)
        assertFalse(duringLoad.isPlaying)
        assertFalse(duringLoad.isEnded)
        assertFalse(duringLoad.isOffline)
        assertFalse(duringLoad.isLocal)
        assertNull(duringLoad.playbackError)
        assertNull(duringLoad.currentStream)
        assertEquals(0L, duringLoad.durationMs)
        assertTrue(duringLoad.audioTracks.isEmpty())
        assertTrue(duringLoad.subtitleTracks.isEmpty())
        assertFalse(duringLoad.showQueueNextOverlay)
        // Must NOT trigger expired-stream refresh for video-b using video-a's error
        assertEquals(refreshCountBeforeSwitch, r34vPlugin.refreshRequests.size)

        secondLoadGate.complete(
            VideoDetail(
                item = sampleVideoItem(SiteId.R34V, "video-b", title = "Video B Loaded"),
                streams = sampleStreams("video-b"),
            ),
        )
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isInitialized)
        assertNull(vm.uiState.value.playbackError)
        assertEquals("Video B Loaded", vm.uiState.value.title)
        collectUi.cancel()
    }

    // ---- 2. P0-13: Guard 0ms force-persist from overwriting resume point on weak network ----

    @Test
    fun forcePersistAtZeroBeforeReadyProtectsExistingResumePoint() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val url = "https://r34v.example/video/weak-net"
        harness.historyRepository.saveWatchProgress(
            WatchProgress(
                siteId = SiteId.R34V,
                mediaId = "weak-net",
                url = url,
                title = "Weak Net Clip",
                positionMs = 95_000L,
                durationMs = 300_000L,
                updatedAt = harness.nowMs,
            ),
        )
        harness.playbackPort.simulateBufferingOnLoad = true

        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.R34V),
            detailHandler = {
                VideoDetail(
                    item = sampleVideoItem(SiteId.R34V, "weak-net", title = "Weak Net Clip"),
                    streams = sampleStreams("weak-net"),
                )
            },
        )
        val vm = harness.createViewModel(
            SiteRegistry(listOf(plugin)),
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "weak-net", url),
        )
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Engine is still buffering at 0ms -> force flush (e.g., back press / background / retry)
        assertEquals(95_000L, vm.uiState.value.resumedFromMs)
        vm.flushWatchProgress()
        advanceUntilIdle()

        val preserved = harness.historyRepository.getWatchProgress(SiteId.R34V, "weak-net")
        assertNotNull(preserved)
        assertEquals(95_000L, preserved!!.positionMs)

        // Once user explicitly seeks to 0ms, force flush is allowed to record 0ms
        vm.seekTo(0L)
        vm.flushWatchProgress()
        advanceUntilIdle()
        val afterUserSeekZero = harness.historyRepository.getWatchProgress(SiteId.R34V, "weak-net")
        assertEquals(0L, afterUserSeekZero!!.positionMs)
        collectUi.cancel()
    }

    // ---- 3. P1-V1: Auto-fullscreen offline/local boundary & settings sheet suppression ----

    @Test
    fun autoFullscreenWorksOnManualOfflinePlayAndNeverFiresInsideSettingsSheet() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        harness.preferencesRepository.setAutoplayVideo(false)
        harness.preferencesRepository.savePlaybackPreferences(
            PlaybackPreferences(siteId = SiteId.R34V, autoFullscreen = true),
        )
        harness.offlinePort.handles["r34v:off-1"] = OfflineMediaHandle.OfflineVideo(
            cacheKey = "r34v:off-1:720p",
            sourceRoot = "/storage/raven",
            quality = "720p",
        )
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.R34V),
            detailHandler = {
                VideoDetail(item = sampleVideoItem(SiteId.R34V, "off-1"), streams = sampleStreams("off-1"))
            },
        )
        val vm = harness.createViewModel(
            SiteRegistry(listOf(plugin)),
            initialArgs = PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "off-1",
                url = "https://r34v.example/video/off-1",
                autoplay = true, // normalized to false by appSettings.autoplayVideo = false
                offlineOnly = true,
            ),
        )
        val effects = mutableListOf<PlayerSideEffect>()
        val collectEffects = launch { vm.sideEffects.collect { effects += it } }
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        harness.playbackPort.simulateVideoSize(1920, 1080)
        advanceUntilIdle()
        // Not playing yet -> zero auto-fullscreen
        assertTrue(effects.none { it is PlayerSideEffect.RequestAutoFullscreen })

        // Even if settings sheet is open when playing starts, must NOT pull into fullscreen
        vm.setActiveSheetOpen(true)
        vm.play()
        advanceUntilIdle()
        assertTrue(effects.none { it is PlayerSideEffect.RequestAutoFullscreen })

        // Pause, close sheet, then manual play edge -> triggers one-shot landscape fullscreen
        vm.pause()
        vm.setActiveSheetOpen(false)
        advanceUntilIdle()
        vm.play()
        advanceUntilIdle()
        val fsEffects = effects.filterIsInstance<PlayerSideEffect.RequestAutoFullscreen>()
        assertEquals(1, fsEffects.size)
        assertTrue(fsEffects.single().landscape)

        collectEffects.cancel()
        collectUi.cancel()
    }

    @Test
    fun enablingAutoFullscreenWhileAlreadyPlayingDoesNotTriggerSurpriseFullscreen() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        harness.preferencesRepository.setAutoplayVideo(false)
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.R34V),
            detailHandler = {
                VideoDetail(item = sampleVideoItem(SiteId.R34V, "mid-toggle"), streams = sampleStreams("mid"))
            },
        )
        val vm = harness.createViewModel(
            SiteRegistry(listOf(plugin)),
            initialArgs = PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "mid-toggle",
                url = "https://r34v.example/video/mid-toggle",
                autoplay = false,
            ),
        )
        val effects = mutableListOf<PlayerSideEffect>()
        val collectEffects = launch { vm.sideEffects.collect { effects += it } }
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        harness.playbackPort.simulateVideoSize(1920, 1080)
        vm.play()
        advanceUntilIdle()

        // User opens settings sheet mid-playback and turns on autoFullscreen
        vm.setActiveSheetOpen(true)
        vm.updateAutoFullscreenPreference(true)
        harness.playbackPort.simulatePosition(15_000L)
        advanceUntilIdle()
        assertTrue(effects.none { it is PlayerSideEffect.RequestAutoFullscreen })

        // Closing settings sheet while already playing also does not yank fullscreen
        vm.setActiveSheetOpen(false)
        harness.playbackPort.simulatePosition(20_000L)
        advanceUntilIdle()
        assertTrue(effects.none { it is PlayerSideEffect.RequestAutoFullscreen })

        collectEffects.cancel()
        collectUi.cancel()
    }

    // ---- 4. Phase 3 Gestures: Edge dead-zone, 700ms double-tap accumulator, long-press lock & ladder ----

    @Test
    fun gestureEdgeDeadZoneProtectsAllFourEdges() {
        val w = 1000f
        val h = 600f
        val inset = 24f
        assertTrue(isInEdgeDeadZone(10f, 300f, w, h, inset))
        assertTrue(isInEdgeDeadZone(990f, 300f, w, h, inset))
        assertTrue(isInEdgeDeadZone(500f, 12f, w, h, inset))
        assertTrue(isInEdgeDeadZone(500f, 590f, w, h, inset))
        assertFalse(isInEdgeDeadZone(100f, 100f, w, h, inset))
        assertFalse(isInEdgeDeadZone(500f, 300f, w, h, inset))
    }

    @Test
    fun doubleTapAccumulatorChainsWithin700msAndResetsOnTimeoutOrSideSwitch() {
        val acc = DoubleTapSkipAccumulator(windowMs = 700L)
        val r1 = acc.recordSkip(PlayerTapZone.RIGHT_FORWARD, stepSeconds = 10, nowMs = 1_000L)
        assertTrue(r1.forward)
        assertEquals(10, r1.totalSeconds)

        val r2 = acc.recordSkip(PlayerTapZone.RIGHT_FORWARD, stepSeconds = 10, nowMs = 1_450L)
        assertEquals(20, r2.totalSeconds)
        assertTrue(r2.pulseKey > r1.pulseKey)

        val r3 = acc.recordSkip(PlayerTapZone.RIGHT_FORWARD, stepSeconds = 10, nowMs = 2_100L)
        assertEquals(30, r3.totalSeconds)

        // Switching side resets accumulation
        val rLeft = acc.recordSkip(PlayerTapZone.LEFT_REWIND, stepSeconds = 10, nowMs = 2_300L)
        assertFalse(rLeft.forward)
        assertEquals(10, rLeft.totalSeconds)

        // Exceeding 700ms window resets accumulation
        val rExpired = acc.recordSkip(PlayerTapZone.LEFT_REWIND, stepSeconds = 10, nowMs = 3_100L)
        assertEquals(10, rExpired.totalSeconds)
    }

    @Test
    fun longPressSpeedLockAndHorizontalSteppingWorkCleanly() = runTest {
        assertTrue(shouldLockLongPressSpeed(deltaY = -60f, lockThresholdPx = 56f))
        assertFalse(shouldLockLongPressSpeed(deltaY = -40f, lockThresholdPx = 56f))
        assertFalse(shouldLockLongPressSpeed(deltaY = 80f, lockThresholdPx = 56f))

        assertEquals(1.5f, resolveLongPressSpeedStep(2.0f, deltaX = -60f, stepWidthPx = 54f), 0.001f)
        assertEquals(2.0f, resolveLongPressSpeedStep(2.0f, deltaX = 10f, stepWidthPx = 54f), 0.001f)
        assertEquals(3.0f, resolveLongPressSpeedStep(2.0f, deltaX = 60f, stepWidthPx = 54f), 0.001f)

        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.R34V),
            detailHandler = {
                VideoDetail(item = sampleVideoItem(SiteId.R34V, "spd-1"), streams = sampleStreams("spd"))
            },
        )
        val vm = harness.createViewModel(
            SiteRegistry(listOf(plugin)),
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "spd-1", "https://r34v.example/video/spd-1"),
        )
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.startTemporarySpeed()
        vm.updateTemporarySpeed(3.0f)
        vm.lockTemporarySpeed()
        advanceUntilIdle()
        // Releasing finger after lock keeps 3.0x active
        vm.stopTemporarySpeed()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isTemporarySpeedActive)
        assertTrue(vm.uiState.value.isTemporarySpeedLocked)
        assertEquals(3.0f, harness.playbackPort.state.value.playbackSpeed, 0.001f)

        // Clicking locked pill unlocks and restores default 1.0x
        vm.unlockTemporarySpeed()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isTemporarySpeedActive)
        assertFalse(vm.uiState.value.isTemporarySpeedLocked)
        assertEquals(1.0f, harness.playbackPort.state.value.playbackSpeed, 0.001f)
        collectUi.cancel()
    }

    // ---- 5. Phase 3 Persistence, Scrubber Bookmark Snap & Incognito Tag Cache ----

    @Test
    fun scrubberSnapsToNearestBookmarkWithinThreshold() {
        val bookmarks = listOf(
            TimeBookmark(id = "1", siteId = SiteId.R34V, mediaId = "v1", url = "", title = "", positionMs = 30_000L, label = "Opening"),
            TimeBookmark(id = "2", siteId = SiteId.R34V, mediaId = "v1", url = "", title = "", positionMs = 120_000L, label = "Climax"),
        )
        val snapped = snapToNearestBookmark(rawPositionMs = 31_000L, durationMs = 200_000L, bookmarks = bookmarks)
        assertEquals("1", snapped?.id)
        val far = snapToNearestBookmark(rawPositionMs = 60_000L, durationMs = 200_000L, bookmarks = bookmarks)
        assertNull(far)
    }

    @Test
    fun volumeBoostSubtitleAppearanceAndResizeModePersistToPreferences() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.R34V),
            detailHandler = {
                VideoDetail(item = sampleVideoItem(SiteId.R34V, "pref-1"), streams = sampleStreams("pref"))
            },
        )
        val vm = harness.createViewModel(
            SiteRegistry(listOf(plugin)),
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "pref-1", "https://r34v.example/video/pref-1"),
        )
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setVolumeBoostPercent(160)
        vm.updateSubtitleAppearance(sizePercent = 140, bottomPercent = 18, strokeAlpha = 0.50f)
        vm.updateDefaultResizeMode(VideoResizeMode.ZOOM)
        advanceUntilIdle()

        val saved = harness.preferencesRepository.currentSettings()
        assertEquals(160, saved.volumeBoostPercent)
        assertEquals(160, harness.playbackPort.lastVolumeBoostPercent)
        assertEquals(1.4f, saved.subtitleFontScale, 0.01f)
        assertEquals(0.18f, saved.subtitleBottomMarginFraction, 0.01f)
        assertEquals(0.50f, saved.subtitleStrokeAlpha, 0.01f)
        assertEquals("ZOOM", saved.defaultResizeMode)
        collectUi.cancel()
    }

    @Test
    fun perSiteIncognitoSkipsDetailTagCachingAndBlockedTermsToggleRespected() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        harness.preferencesRepository.setSiteIncognito(SiteId.R34V, true)
        harness.blockedTermsRepository.addTerm(SiteId.GLOBAL, "spoiler")

        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.R34V),
            detailHandler = {
                VideoDetail(
                    item = sampleVideoItem(SiteId.R34V, "incog-1"),
                    streams = sampleStreams("incog"),
                    tags = listOf(TagRef(slug = "blonde", label = "blonde")),
                    related = listOf(
                        sampleVideoItem(SiteId.R34V, "rel-blocked", title = "Hidden", tags = listOf(TagRef(slug = "spoiler", label = "spoiler"))),
                    ),
                )
            },
        )
        val vm = harness.createViewModel(
            SiteRegistry(listOf(plugin)),
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "incog-1", "https://r34v.example/video/incog-1"),
        )
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Per-site incognito must NOT write tags into MediaTagCacheRepository
        assertTrue(harness.mediaTagCacheRepository.getTags(SiteId.R34V, "incog-1").isEmpty())
        // With blockedTermsEnabled = true (default), related item with "spoiler" is filtered
        assertTrue(vm.uiState.value.relatedItems.isEmpty())

        // Turning blockedTermsEnabled = false restores blocked related items
        harness.preferencesRepository.setBlockedTermsEnabled(false)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.relatedItems.size)
        collectUi.cancel()
    }

    // ---- 6. Phase 4: Local Offline Intro / Outro Skip Rule Engine ----

    @Test
    fun skipRuleEngineResolvesSeriesKeyAndEvaluatesIntroOutroPrompts() = runTest {
        val k1 = PlayerSkipRuleEngine.resolveSeriesKey("ep1", "Cyber Odyssey EP01")
        val k2 = PlayerSkipRuleEngine.resolveSeriesKey("ep2", "Cyber Odyssey 第02集")
        val k3 = PlayerSkipRuleEngine.resolveSeriesKey("ep3", "Cyber Odyssey [03]")
        assertEquals(k1, k2)
        assertEquals(k2, k3)

        val rule = SeriesSkipRule(
            siteId = SiteId.R34V,
            seriesKey = k1,
            introStartMs = 5_000L,
            introEndMs = 95_000L,
            outroStartMs = 30_000L,
            autoSkip = false,
        )
        val intro = PlayerSkipRuleEngine.evaluatePrompt(rule, positionMs = 15_000L, durationMs = 300_000L)
        assertNotNull(intro)
        assertEquals(SkipPromptKind.INTRO, intro!!.kind)
        assertEquals(95_000L, intro.targetPositionMs)

        val outro = PlayerSkipRuleEngine.evaluatePrompt(rule, positionMs = 275_000L, durationMs = 300_000L)
        assertNotNull(outro)
        assertEquals(SkipPromptKind.OUTRO, outro!!.kind)

        // Dismissed intro returns null
        assertNull(PlayerSkipRuleEngine.evaluatePrompt(rule, positionMs = 15_000L, durationMs = 300_000L, introDismissed = true))

        // End-to-end ViewModel check with autoSkip = true (must seek without triggering fullscreen)
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.R34V),
            detailHandler = {
                VideoDetail(
                    item = sampleVideoItem(SiteId.R34V, "ep1", title = "Cyber Odyssey EP01"),
                    streams = sampleStreams("ep1"),
                )
            },
        )
        val vm = harness.createViewModel(
            SiteRegistry(listOf(plugin)),
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "ep1", "https://r34v.example/video/ep1", title = "Cyber Odyssey EP01"),
        )
        val effects = mutableListOf<PlayerSideEffect>()
        val collectEffects = launch { vm.sideEffects.collect { effects += it } }
        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.saveSkipRule(introStartSeconds = 0, introEndSeconds = 90, outroDurationSeconds = 20, autoSkip = true)
        advanceUntilIdle()
        harness.playbackPort.simulatePosition(10_000L)
        vm.evaluateSkipRuleTick()
        advanceUntilIdle()

        assertEquals(90_000L, harness.playbackPort.state.value.positionMs)
        assertTrue(effects.none { it is PlayerSideEffect.RequestAutoFullscreen })
        collectEffects.cancel()
        collectUi.cancel()
    }

    // ---- 7. RC-3: AudioWorkViewModel favorites, shelves, progress, blocked terms & tag cache ----

    @Test
    fun audioWorkViewModelSupportsFavoriteShelvesBlockedTermsProgressAndTagCache() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val fakeAudio = FakeAudioWorkPlaybackPort()
        harness.blockedTermsRepository.addTerm(SiteId.GLOBAL, "spoiler")

        val audioSite = SiteId.of("asmr100")
        val detail = VideoDetail(
            item = MediaItem(
                siteId = audioSite,
                id = "rj1001",
                url = "https://asmr.example/work/rj1001",
                kind = MediaKind.AUDIO,
                title = "Rainy Night Whisper",
                coverUrl = "https://asmr.example/cover/rj1001.jpg",
            ),
            streams = listOf(
                VideoStream(quality = "mp3", label = "Track 1", url = "https://asmr.example/t1.mp3"),
                VideoStream(quality = "mp3", label = "Track 2", url = "https://asmr.example/t2.mp3"),
            ),
            tags = listOf(TagRef(slug = "ear_cleaning", label = "掏耳")),
            related = listOf(
                MediaItem(
                    siteId = audioSite,
                    id = "rj-clean",
                    url = "https://asmr.example/work/rj-clean",
                    kind = MediaKind.AUDIO,
                    title = "Clean Work",
                ),
                MediaItem(
                    siteId = audioSite,
                    id = "rj-blocked",
                    url = "https://asmr.example/work/rj-blocked",
                    kind = MediaKind.AUDIO,
                    title = "Blocked Work",
                    tags = listOf(TagRef(slug = "spoiler", label = "spoiler")),
                ),
            ),
        )
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(audioSite, "ASMR100"),
            detailHandler = { detail },
        )
        val route = RavenRoute.AudioWork(
            siteId = audioSite.value,
            mediaId = "rj1001",
            url = "https://asmr.example/work/rj1001",
            title = "Rainy Night Whisper",
        )
        val vm = AudioWorkViewModel(
            route = route,
            siteRegistry = SiteRegistry(listOf(plugin)),
            playbackPort = fakeAudio,
            dispatchers = harness.dispatchers,
            favoriteRepository = harness.favoriteRepository,
            shelfRepository = harness.shelfRepository,
            historyRepository = harness.historyRepository,
            blockedTermsRepository = harness.blockedTermsRepository,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagDictionaryRepository = harness.tagDictionaryRepository,
            tagDictionary = harness.tagDictionary,
            preferencesRepository = harness.preferencesRepository,
            clockMs = harness.clock,
        )

        val collectUi = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // 0. Entering an audio work must NOT auto-play
        assertTrue(fakeAudio.playCalls.isEmpty())
        assertFalse(vm.uiState.value.isLoadedWorkActive)

        // 1. Blocked related item filtered out
        assertEquals(listOf("rj-clean"), vm.uiState.value.filteredRelated.map { it.id })

        // 2. Detail tags cached when not incognito
        val cachedTags = harness.mediaTagCacheRepository.getTags(audioSite, "rj1001")
        assertEquals(listOf("ear_cleaning"), cachedTags.map { it.slug })

        // 3. Favorite toggle uses FavoriteKind.AUDIO
        vm.toggleFavorite()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isFavorite)
        assertTrue(harness.favoriteRepository.observeIsFavorite(audioSite, FavoriteKind.AUDIO, "rj1001").first())

        // 4. Create shelf and add uses MediaKind.AUDIO
        vm.createShelfAndAdd("助眠精选")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.containingShelfIds.isNotEmpty())
        assertTrue(vm.uiState.value.shelves.any { it.shelf.name == "助眠精选" })

        // The playback controller writes history even when no detail page exists.
        vm.playPrimaryAction()
        advanceUntilIdle()
        assertEquals(1, fakeAudio.playCalls.size)
        harness.historyRepository.saveWatchProgress(
            WatchProgress(
                siteId = audioSite,
                mediaId = "rj1001",
                url = detail.item.url,
                title = detail.item.title,
                positionMs = 42_000L,
                durationMs = 180_000L,
                quality = "track:1",
                updatedAt = harness.nowMs,
            ),
        )
        advanceUntilIdle()
        assertEquals(AudioResumeTarget(1, 42_000L), vm.uiState.value.savedResume)

        collectUi.cancel()
    }
}

internal class FakeAudioWorkPlaybackPort(
    initialState: AudioPlaybackState? = null,
) : AudioWorkPlaybackPort {
    private val _state = MutableStateFlow(initialState)
    override val state: StateFlow<AudioPlaybackState?> = _state.asStateFlow()

    private val _repeatMode = MutableStateFlow(AudioRepeatMode.SEQUENTIAL)
    override val repeatMode: StateFlow<AudioRepeatMode> = _repeatMode.asStateFlow()

    private val _sleepTimer = MutableStateFlow(AudioSleepTimerState())
    override val sleepTimer: StateFlow<AudioSleepTimerState> = _sleepTimer.asStateFlow()

    val playCalls = mutableListOf<AudioWorkPlayback>()
    val speedCalls = mutableListOf<Float>()
    val seekTrackCalls = mutableListOf<Int>()
    var resumeCalls: Int = 0
    var pauseCalls: Int = 0
    var toggleCalls: Int = 0
    var stopCalls: Int = 0
    var clearErrorCalls: Int = 0

    override fun play(request: AudioWorkPlayback) {
        playCalls += request
        _state.value = AudioPlaybackState(
            siteId = request.siteId,
            mediaId = request.mediaId,
            workUrl = request.workUrl,
            title = request.title,
            coverUrl = request.coverUrl,
            trackLabels = request.trackLabels,
            currentTrackIndex = request.startTrackIndex,
            isPlaying = true,
            isBuffering = false,
            positionMs = request.startPositionMs,
            durationMs = 180_000L,
            speed = speedCalls.lastOrNull() ?: 1.0f,
            repeatMode = _repeatMode.value,
        )
    }

    fun emitProgress(trackIndex: Int, positionMs: Long, durationMs: Long) {
        _state.update {
            it?.copy(
                currentTrackIndex = trackIndex,
                positionMs = positionMs,
                durationMs = durationMs,
            )
        }
    }

    fun emitError(message: String) {
        _state.update { it?.copy(isPlaying = false, errorMessage = message) }
    }

    override fun resume() {
        resumeCalls++
        _state.update { it?.copy(isPlaying = true) }
    }

    override fun pause() {
        pauseCalls++
        _state.update { it?.copy(isPlaying = false) }
    }

    override fun togglePlayPause() {
        toggleCalls++
        _state.update { it?.copy(isPlaying = !it.isPlaying) }
    }

    override fun seekTo(positionMs: Long) { _state.update { it?.copy(positionMs = positionMs.coerceAtLeast(0L)) } }
    override fun seekBy(deltaMs: Long) { seekTo((_state.value?.positionMs ?: 0L) + deltaMs) }
    override fun seekToTrack(index: Int) {
        seekTrackCalls += index
        _state.update { it?.copy(currentTrackIndex = index, positionMs = 0L) }
    }

    override fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(AudioPlaybackController.MIN_SPEED, AudioPlaybackController.MAX_SPEED)
        speedCalls += clamped
        _state.update { it?.copy(speed = clamped) }
    }

    override fun setRepeatMode(mode: AudioRepeatMode) {
        _repeatMode.value = mode
        _state.update { it?.copy(repeatMode = mode) }
    }

    override fun setSleepTimerMinutes(minutes: Int): Boolean {
        if (minutes !in AudioPlaybackController.MIN_SLEEP_MINUTES..AudioPlaybackController.MAX_SLEEP_MINUTES) {
            return false
        }
        _sleepTimer.value = AudioSleepTimerState(
            remainingMs = minutes * 60_000L,
            durationMinutes = minutes,
            stopAfterCurrentTrack = false,
        )
        return true
    }

    override fun setSleepAfterCurrentTrack() {
        _sleepTimer.value = AudioSleepTimerState(stopAfterCurrentTrack = true)
    }

    override fun cancelSleepTimer() {
        _sleepTimer.value = AudioSleepTimerState()
    }

    override fun clearError() {
        clearErrorCalls++
        _state.update { it?.copy(errorMessage = null) }
    }

    override fun stop() {
        stopCalls++
        _sleepTimer.value = AudioSleepTimerState()
        _state.value = null
    }
}
