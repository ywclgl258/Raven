package com.raven.app.feature.player

import app.cash.turbine.test
import androidx.media3.common.PlaybackException
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun buildRegistry(
        r34vDetailHandler: (suspend (String) -> VideoDetail)? = null,
        r34vRefreshHandler: (suspend (String) -> List<VideoStream>)? = null,
        hanimeDetailHandler: (suspend (String) -> VideoDetail)? = null,
    ): Pair<SiteRegistry, FakeVideoSitePlugin> {
        val defaultR34v: suspend (String) -> VideoDetail = { url ->
            val id = url.substringAfterLast('/')
            VideoDetail(
                item = sampleVideoItem(
                    siteId = SiteId.R34V,
                    id = id,
                    title = "Video $id",
                    tags = listOf(
                        TagRef(slug = "blonde", label = "blonde"),
                        TagRef(slug = "3d", label = "3d"),
                    ),
                ),
                description = "Highlights at 01:30 and 02:45",
                streams = sampleStreams(id),
                tags = listOf(
                    TagRef(slug = "blonde", label = "blonde"),
                    TagRef(slug = "spoiler", label = "spoiler"),
                ),
                related = listOf(
                    sampleVideoItem(
                        siteId = SiteId.R34V,
                        id = "rel-clean",
                        title = "Clean Related",
                        tags = listOf(TagRef(slug = "3d", label = "3d")),
                    ),
                    sampleVideoItem(
                        siteId = SiteId.R34V,
                        id = "rel-spoiler",
                        title = "Spoiler Related",
                        tags = listOf(TagRef(slug = "spoiler", label = "spoiler")),
                    ),
                ),
            )
        }
        val r34vPlugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.R34V, "Rule34Video"),
            detailHandler = r34vDetailHandler ?: defaultR34v,
            refreshHandler = r34vRefreshHandler,
        )
        val hanimePlugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(SiteId.HANIME1, "Hanime1"),
            detailHandler = hanimeDetailHandler ?: { url ->
                val id = url.substringAfterLast('/')
                VideoDetail(
                    item = sampleVideoItem(SiteId.HANIME1, id, title = "Hanime $id"),
                    streams = sampleStreams("hanime_$id"),
                )
            },
        )
        return SiteRegistry(listOf(r34vPlugin, hanimePlugin)) to r34vPlugin
    }

    @Test
    fun loadsVideoDetailAndAutoResumesFromResumableWatchProgress() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()

        harness.historyRepository.saveWatchProgress(
            WatchProgress(
                siteId = SiteId.R34V,
                mediaId = "v100",
                url = "https://r34v.example/video/v100",
                title = "Video v100",
                positionMs = 45_000L,
                durationMs = 300_000L,
                updatedAt = harness.nowMs,
            ),
        )

        val args = PlayerLaunchArgs(
            siteId = SiteId.R34V,
            mediaId = "v100",
            url = "https://r34v.example/video/v100",
            title = "Video v100",
        )
        val vm = harness.createViewModel(registry, initialArgs = args)

        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertFalse(state.local.isLoadingDetail)
            assertNull(state.local.loadError)
            assertEquals("Video v100", state.title)
            assertEquals("Rule34Video", state.local.siteDisplayName)
            assertEquals(45_000L, state.local.resumedFromMs)
            assertEquals(45_000L, state.positionMs)
            // TagDictionary translated "blonde" -> "金发"
            assertEquals("金发", state.tags.first { it.tag.slug == "blonde" }.displayLabel)
            assertEquals(1, harness.playbackPort.onlineLoads.size)
            assertEquals(45_000L, harness.playbackPort.onlineLoads.single().startPositionMs)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun timeBookmarkOverridesExistingWatchProgress() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val url = "https://r34v.example/video/bookmarked"
        harness.historyRepository.saveWatchProgress(
            WatchProgress(
                siteId = SiteId.R34V, mediaId = "bookmarked", url = url, title = "Bookmarked",
                positionMs = 45_000L, durationMs = 300_000L, updatedAt = harness.nowMs,
            ),
        )
        harness.createViewModel(
            registry, initialArgs = PlayerLaunchArgs(SiteId.R34V, "bookmarked", url, startPositionMs = 9_000L),
        )

        advanceUntilIdle()

        assertEquals(9_000L, harness.playbackPort.onlineLoads.single().startPositionMs)
    }

    @Test
    fun completedWatchProgressRestartsFromZero() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()

        harness.historyRepository.saveWatchProgress(
            WatchProgress(
                siteId = SiteId.R34V,
                mediaId = "v101",
                url = "https://r34v.example/video/v101",
                title = "Completed Clip",
                positionMs = 290_000L,
                durationMs = 300_000L,
                updatedAt = harness.nowMs,
            ),
        )

        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v101", "https://r34v.example/video/v101"),
        )
        advanceUntilIdle()

        assertEquals(0L, harness.playbackPort.onlineLoads.single().startPositionMs)
        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertEquals("v101", state.mediaId)
            assertNull(state.local.resumedFromMs)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun deleteOfflineVideoTargetsOnlyConfirmedQualityAndReleasesPlayback() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val args = PlayerLaunchArgs(SiteId.R34V, "v-off", "https://r34v.example/video/v-off", offlineOnly = true)
        val completed = DownloadItem(
            "r34v:v-off:720p", args.siteId, args.mediaId, args.url, "Video",
            kind = DownloadKind.VIDEO, status = DownloadStatus.COMPLETED, quality = "720p",
        )
        val other = completed.copy(id = "r34v:v-off:480p", quality = "480p")
        val queued = completed.copy(id = "queued", status = DownloadStatus.QUEUED)
        harness.offlinePort.downloadsFlow.value = listOf(queued, completed, other)
        harness.offlinePort.handles["r34v:v-off"] = OfflineMediaHandle.OfflineVideo(
            cacheKey = completed.id, sourceRoot = "/storage/raven", quality = "720p",
        )
        val vm = harness.createViewModel(registry, initialArgs = args)
        val effects = mutableListOf<PlayerSideEffect>()
        val collector = launch { vm.structuralUiState.collect {} }
        val sideEffects = launch { vm.sideEffects.collect { effects += it } }
        advanceUntilIdle()
        assertEquals(listOf(completed, other), vm.uiState.value.completedDownloads)
        harness.playbackPort.simulatePosition(32_000L)
        vm.deleteDownload(queued)
        vm.deleteDownload(other)
        advanceUntilIdle()
        assertFalse(harness.playbackPort.released)
        assertEquals(completed.id, harness.playbackPort.state.value.offlineDownloadId)
        assertFalse(PlayerSideEffect.CloseAfterRemoval in effects)
        vm.deleteDownload(completed)
        advanceUntilIdle()
        assertTrue(harness.playbackPort.released)
        assertTrue(PlayerSideEffect.CloseAfterRemoval in effects)
        assertEquals(listOf(other, completed), harness.offlinePort.removed)
        assertEquals(32_000L, harness.historyRepository.getWatchProgress(args.siteId, args.mediaId)?.positionMs)
        collector.cancel()
        sideEffects.cancel()
    }

    @Test
    fun failedVideoRemovalRestoresPositionAndRejectsDuplicateRequests() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val args = PlayerLaunchArgs(SiteId.R34V, "cached", "https://r34v.example/video/cached", autoplay = false, offlineOnly = true)
        val item = DownloadItem(
            "r34v:cached:720p", args.siteId, args.mediaId, args.url, "Video",
            kind = DownloadKind.VIDEO, status = DownloadStatus.COMPLETED, quality = "720p",
        )
        harness.offlinePort.downloadsFlow.value = listOf(item)
        harness.offlinePort.handles[args.compositeKey] = OfflineMediaHandle.OfflineVideo(
            cacheKey = item.id, sourceRoot = "/storage/raven", quality = "720p",
        )
        val blocked = CompletableDeferred<Boolean>()
        var attempts = 0
        harness.offlinePort.onDelete = { attempts++; blocked.await() }
        val vm = harness.createViewModel(registry, initialArgs = args)
        val effects = mutableListOf<PlayerSideEffect>()
        val collector = launch { vm.structuralUiState.collect {} }
        val sideEffects = launch { vm.sideEffects.collect { effects += it } }
        advanceUntilIdle()
        harness.playbackPort.simulatePosition(24_000L)
        vm.deleteDownload(item)
        runCurrent()
        vm.deleteDownload(item)
        blocked.complete(false)
        advanceUntilIdle()
        assertEquals(1, attempts)
        assertTrue(harness.playbackPort.state.value.isInitialized)
        assertFalse(harness.playbackPort.state.value.isPlaying)
        assertEquals(24_000L, harness.playbackPort.state.value.positionMs)
        assertTrue(PlayerSideEffect.ShowMessage("下载状态已变化，请重新确认") in effects)

        harness.offlinePort.onDelete = { throw java.io.IOException("存储不可用") }
        harness.playbackPort.simulatePosition(42_000L)
        vm.deleteDownload(item)
        advanceUntilIdle()
        assertEquals(item.id, harness.playbackPort.state.value.offlineDownloadId)
        assertEquals(42_000L, harness.playbackPort.state.value.positionMs)
        assertTrue(PlayerSideEffect.ShowMessage("存储不可用") in effects)
        assertFalse(PlayerSideEffect.CloseAfterRemoval in effects)
        collector.cancel()
        sideEffects.cancel()
    }

    @Test
    fun offlineHandleLoadsOfflineAndOfflineOnlyBlocksNetworkFallback() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, plugin) = buildRegistry()

        harness.offlinePort.handles["r34v:v-off"] = OfflineMediaHandle.OfflineVideo(
            cacheKey = "r34v:v-off:720p",
            sourceRoot = "/storage/raven",
            quality = "720p",
        )

        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "v-off",
                url = "https://r34v.example/video/v-off",
                title = "Offline Cached Video",
                offlineOnly = true,
            ),
        )
        advanceUntilIdle()

        assertEquals(1, harness.playbackPort.offlineLoads.size)
        assertEquals(0, harness.playbackPort.onlineLoads.size)
        assertTrue(plugin.detailRequests.isEmpty())

        // Now request an uncached video with offlineOnly = true -> must error without hitting network
        vm.open(
            PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "v-missing",
                url = "https://r34v.example/video/v-missing",
                offlineOnly = true,
            ),
        )
        advanceUntilIdle()

        assertTrue(plugin.detailRequests.isEmpty())
        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            val error = requireNotNull(state.local.loadError)
            assertTrue(error.contains("离线"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun sessionUserSpeedTakesPrecedenceOverSiteDefaultAndRestoresAfterLongPress() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()

        harness.preferencesRepository.playback.savePlaybackPreferences(
            PlaybackPreferences(
                siteId = SiteId.R34V,
                defaultSpeed = 1.25f,
                longPressSpeed = 2.5f,
            ),
        )
        harness.preferencesRepository.playback.savePlaybackPreferences(
            PlaybackPreferences(
                siteId = SiteId.HANIME1,
                defaultSpeed = 1.0f,
                longPressSpeed = 2.0f,
            ),
        )

        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v1", "https://r34v.example/video/v1"),
        )
        advanceUntilIdle()

        // Initially inherits per-site default speed (1.25x)
        assertEquals(1.25f, harness.playbackPort.state.value.playbackSpeed, 0.001f)

        // User explicitly selects session speed 1.75x
        vm.setSessionSpeed(1.75f)
        advanceUntilIdle()
        assertEquals(1.75f, harness.playbackPort.state.value.playbackSpeed, 0.001f)

        // Updating site default speed must NOT override explicit session userSpeed
        harness.preferencesRepository.playback.savePlaybackPreferences(
            PlaybackPreferences(siteId = SiteId.R34V, defaultSpeed = 1.5f, longPressSpeed = 2.5f),
        )
        advanceUntilIdle()
        assertEquals(1.75f, harness.playbackPort.state.value.playbackSpeed, 0.001f)

        // Long press activates temporary longPressSpeed (2.5x); release restores session userSpeed (1.75x)
        vm.startTemporarySpeed()
        assertEquals(2.5f, harness.playbackPort.state.value.playbackSpeed, 0.001f)
        vm.stopTemporarySpeed()
        assertEquals(1.75f, harness.playbackPort.state.value.playbackSpeed, 0.001f)

        // In-place switch to another video on another site still preserves session userSpeed (1.75x)
        vm.selectRelatedVideo(sampleVideoItem(SiteId.HANIME1, "h1", title = "Hanime 1"))
        advanceUntilIdle()
        assertEquals(1.75f, harness.playbackPort.state.value.playbackSpeed, 0.001f)

        // Explicit reset drops back to active site's default speed (1.0x for HANIME1)
        vm.resetSessionSpeedToDefault()
        advanceUntilIdle()
        assertEquals(1.0f, harness.playbackPort.state.value.playbackSpeed, 0.001f)
    }

    @Test
    fun abLoopValidatesBoundsRepeatsOnTickAndAutoClearsOnSeekOutsideRange() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-loop", "https://r34v.example/video/v-loop"),
        )
        advanceUntilIdle()

        // Set A = 20s
        harness.playbackPort.simulatePosition(20_000L)
        vm.setLoopA()
        assertEquals(20_000L, harness.playbackPort.state.value.loopRange.startMs)
        assertFalse(harness.playbackPort.state.value.loopRange.isActive)

        // Invalid B (< 1s after A) is rejected cleanly
        harness.playbackPort.simulatePosition(20_500L)
        assertFalse(vm.setLoopB())
        assertFalse(harness.playbackPort.state.value.loopRange.isActive)

        // Valid B = 40s activates loop
        harness.playbackPort.simulatePosition(40_000L)
        assertTrue(vm.setLoopB())
        assertTrue(harness.playbackPort.state.value.loopRange.isActive)

        // Reaching B while playing jumps back to A on loop tick
        harness.playbackPort.simulatePosition(40_200L)
        assertTrue(harness.playbackPort.evaluateLoopTick())
        assertEquals(20_000L, harness.playbackPort.currentPositionMs())

        // Manual seek inside [20s, 40s) keeps loop active
        vm.seekTo(30_000L)
        assertTrue(harness.playbackPort.state.value.loopRange.isActive)

        // Manual seek outside [20s, 40s) clears A-B loop automatically
        vm.seekTo(55_000L)
        assertEquals(VideoLoopRange.NONE, harness.playbackPort.state.value.loopRange)
    }

    @Test
    fun sleepTimerSupportsPresetsCustomDurationCountdownAndAutoPauseViaElapsedRealtime() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher, elapsedMs = 100_000L)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-sleep", "https://r34v.example/video/v-sleep"),
        )
        advanceUntilIdle()
        assertTrue(harness.playbackPort.state.value.isPlaying)

        // Reject out-of-range durations
        assertFalse(vm.setSleepTimerMinutes(0))
        assertFalse(vm.setSleepTimerMinutes(181))

        // Set custom 2-minute sleep timer
        assertTrue(vm.setSleepTimerMinutes(2))
        harness.elapsedMs += 60_000L
        assertFalse(vm.evaluateSleepTimerTick())
        assertTrue(harness.playbackPort.state.value.isPlaying)

        vm.uiState.test {
            advanceUntilIdle()
            val midState = expectMostRecentItem()
            assertTrue(midState.sleepTimer.isActive)
            assertEquals(60_000L, midState.sleepTimer.remainingMs)
            assertEquals("01:00", midState.sleepTimer.formattedRemaining)
            cancelAndIgnoreRemainingEvents()
        }

        // Advance monotonic clock past deadline -> pauses playback & clears sleep timer
        vm.sideEffects.test {
            harness.playbackPort.simulatePosition(50_000L)
            harness.elapsedMs += 60_000L
            assertTrue(vm.evaluateSleepTimerTick())
            advanceUntilIdle()

            assertFalse(harness.playbackPort.state.value.isPlaying)
            val effect = awaitItem()
            assertTrue(effect is PlayerSideEffect.ShowMessage)
            assertTrue((effect as PlayerSideEffect.ShowMessage).message.contains("暂停"))
            cancelAndIgnoreRemainingEvents()
        }

        // Watch progress was flushed upon sleep expiry
        val saved = harness.historyRepository.getWatchProgress(SiteId.R34V, "v-sleep")
        assertNotNull(saved)
        assertEquals(50_000L, saved!!.positionMs)
    }

    @Test
    fun expiredStreamRefreshesStrictlyOnce() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val refreshedStreams = listOf(
            VideoStream(quality = "720p", label = "720p", url = "https://cdn.example/fresh/720p.mp4"),
            VideoStream(quality = "480p", label = "480p", url = "https://cdn.example/fresh/480p.mp4"),
        )
        val (registry, plugin) = buildRegistry(
            r34vRefreshHandler = { refreshedStreams },
        )

        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-exp", "https://r34v.example/video/v-exp"),
        )
        advanceUntilIdle()

        // First playback error triggers 1-time refresh
        harness.playbackPort.simulateError("HTTP 403 expired")
        advanceUntilIdle()

        assertEquals(1, plugin.refreshRequests.size)
        assertTrue(harness.playbackPort.state.value.hasRefreshedExpiredStream)
        assertEquals("https://cdn.example/fresh/720p.mp4", harness.playbackPort.state.value.currentStream?.url)

        // Second playback error must NOT trigger another refresh
        harness.playbackPort.simulateError("HTTP 403 again")
        advanceUntilIdle()
        assertEquals(1, plugin.refreshRequests.size)
    }

    @Test
    fun stallTickPromptsForConfirmationWithoutAutoDowngrading() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-stall", "https://r34v.example/video/v-stall"),
        )
        advanceUntilIdle()
        harness.playbackPort.syncSnapshot(clearError = true)
        val initialQuality = harness.playbackPort.state.value.currentStream?.quality
        harness.playbackPort.nextStallDowngradeStream =
            VideoStream(quality = "480p", label = "480p", url = "https://cdn.example/480p.mp4")

        vm.lifecycle.evaluateStallPromptTick(harness.elapsedMs)

        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertEquals("480p", state.activeDowngradePrompt?.targetStream?.quality)
            assertEquals(initialQuality, state.currentStream?.quality)
            assertEquals(0, state.autoDowngradeCount)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun confirmingDowngradePromptLowersQualityAndIncrementsCounter() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-stall-confirm", "https://r34v.example/video/v-stall-confirm"),
        )
        advanceUntilIdle()
        harness.playbackPort.syncSnapshot(clearError = true)
        harness.playbackPort.nextStallDowngradeStream =
            VideoStream(quality = "480p", label = "480p", url = "https://cdn.example/480p.mp4")

        vm.lifecycle.evaluateStallPromptTick(harness.elapsedMs)
        vm.confirmDowngradePrompt()

        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertNull(state.activeDowngradePrompt)
            assertEquals(1, state.autoDowngradeCount)
            assertEquals("480p", state.currentStream?.quality)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun dismissingDowngradePromptKeepsCurrentQualityAndSuppressesRepeatPromptForSameStream() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-stall-dismiss", "https://r34v.example/video/v-stall-dismiss"),
        )
        advanceUntilIdle()
        harness.playbackPort.syncSnapshot(clearError = true)
        val initialQuality = harness.playbackPort.state.value.currentStream?.quality
        harness.playbackPort.nextStallDowngradeStream =
            VideoStream(quality = "480p", label = "480p", url = "https://cdn.example/480p.mp4")

        vm.lifecycle.evaluateStallPromptTick(harness.elapsedMs)
        vm.dismissDowngradePrompt()
        vm.lifecycle.evaluateStallPromptTick(harness.elapsedMs + 25_000L)

        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertNull(state.activeDowngradePrompt)
            assertEquals(initialQuality, state.currentStream?.quality)
            assertEquals(0, state.autoDowngradeCount)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun downgradePromptAutoDismissesAfterPlaybackRecoveryKeepingCurrentQuality() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-stall-recover", "https://r34v.example/video/v-stall-recover"),
        )
        advanceUntilIdle()
        harness.playbackPort.syncSnapshot(clearError = true)
        val initialQuality = harness.playbackPort.state.value.currentStream?.quality
        harness.playbackPort.nextStallDowngradeStream =
            VideoStream(quality = "480p", label = "480p", url = "https://cdn.example/480p.mp4")
        harness.playbackPort.simulateBuffering(true)

        vm.lifecycle.evaluateStallPromptTick(harness.elapsedMs)
        assertNotNull(vm.localState.value.activeDowngradePrompt)

        harness.playbackPort.simulateBuffering(false)
        vm.lifecycle.evaluateStallPromptTick(harness.elapsedMs)
        assertNotNull(vm.localState.value.activeDowngradePrompt)

        vm.lifecycle.evaluateStallPromptTick(
            harness.elapsedMs + PlayerLifecycle.DOWNGRADE_PROMPT_RECOVERY_DISMISS_MS,
        )

        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertNull(state.activeDowngradePrompt)
            assertEquals(initialQuality, state.currentStream?.quality)
            assertEquals(0, state.autoDowngradeCount)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun manualQualitySelectionClearsActiveDowngradePrompt() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-stall-manual", "https://r34v.example/video/v-stall-manual"),
        )
        advanceUntilIdle()
        harness.playbackPort.syncSnapshot(clearError = true)
        harness.playbackPort.nextStallDowngradeStream =
            VideoStream(quality = "480p", label = "480p", url = "https://cdn.example/480p.mp4")

        vm.lifecycle.evaluateStallPromptTick(harness.elapsedMs)
        assertNotNull(vm.localState.value.activeDowngradePrompt)

        vm.selectStream(
            VideoStream(quality = "1080p", label = "1080p", url = "https://cdn.example/1080p.mp4"),
            saveAsSiteDefault = false,
        )

        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertNull(state.activeDowngradePrompt)
            assertEquals("1080p", state.currentStream?.quality)
            assertEquals(0, state.autoDowngradeCount)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun stallDowngradeHoldsWhenAlreadyAtLowestTier() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-low", "https://r34v.example/video/v-low"),
        )
        advanceUntilIdle()
        harness.playbackPort.syncSnapshot(clearError = true)
        harness.playbackPort.nextStallDowngradeStream = harness.playbackPort.state.value.currentStream

        assertNull(harness.playbackPort.evaluateStallTick())
        assertEquals(0, harness.playbackPort.state.value.autoDowngradeCount)
    }

    @Test
    fun pendingEngineDowngradePromptsWithoutSwitchingUntilUserConfirms() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-watchdog", "https://r34v.example/video/v-watchdog"),
        )
        advanceUntilIdle()
        harness.playbackPort.syncSnapshot(clearError = true)
        val initialQuality = harness.playbackPort.state.value.currentStream?.quality
        val lower = VideoStream(quality = "480p", label = "480p", url = "https://cdn.example/480p.mp4")

        harness.playbackPort.simulatePendingDowngrade(lower, "长时间无画面")

        vm.uiState.test {
            advanceUntilIdle()
            val prompted = expectMostRecentItem()
            assertEquals("长时间无画面", prompted.activeDowngradePrompt?.reasonLabel)
            assertEquals("480p", prompted.activeDowngradePrompt?.targetStream?.quality)
            assertEquals(initialQuality, prompted.currentStream?.quality)
            assertEquals(0, prompted.autoDowngradeCount)

            vm.confirmDowngradePrompt()
            advanceUntilIdle()
            val confirmed = expectMostRecentItem()
            assertNull(confirmed.activeDowngradePrompt)
            assertEquals("480p", confirmed.currentStream?.quality)
            assertEquals(1, confirmed.autoDowngradeCount)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun relatedVideoSwitchesInPlaceAndFlushesPreviousWatchProgress() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()

        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-first", "https://r34v.example/video/v-first"),
        )
        advanceUntilIdle()
        harness.playbackPort.simulatePosition(72_000L)

        vm.selectRelatedVideo(sampleVideoItem(SiteId.R34V, "rel-clean", title = "Clean Related"))
        advanceUntilIdle()
        assertEquals("rel-clean", vm.activeLaunchArgs.value?.mediaId)

        // Previous video progress flushed before switching
        val prevSaved = harness.historyRepository.getWatchProgress(SiteId.R34V, "v-first")
        assertNotNull(prevSaved)
        assertEquals(72_000L, prevSaved!!.positionMs)

        // New video is active in-place
        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertEquals("rel-clean", state.mediaId)
            assertEquals("Video rel-clean", state.title)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun sequentialQueueDisplaysNextConfirmationAndAdvancesInPlace() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()

        val q1 = sampleVideoItem(SiteId.R34V, "q1", title = "Queue Item 1")
        val q2 = sampleVideoItem(SiteId.R34V, "q2", title = "Queue Item 2")
        val q3 = sampleVideoItem(SiteId.R34V, "q3", title = "Queue Item 3")
        val session = harness.playbackQueueStore.start(
            title = "稍后看",
            shelfId = "watch-later",
            items = listOf(q1, q2, q3),
        )

        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs.fromMediaItem(q1, queueToken = session.token),
        )

        vm.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            val queue = requireNotNull(initial.queue)
            assertEquals(0, queue.currentIndex)
            assertEquals(3, queue.totalCount)
            assertEquals("q2", queue.nextItem?.id)
            assertFalse(initial.showQueueNextOverlay)

            // Video reaches end -> overlay prompt appears & item 1 marked completed
            harness.playbackPort.simulateEnded()
            advanceUntilIdle()
            val ended = expectMostRecentItem()
            assertTrue(ended.showQueueNextOverlay)
            assertTrue(harness.historyRepository.getWatchProgress(SiteId.R34V, "q1")?.completed == true)

            // Confirm queue next -> switches IN-PLACE to q2 with same queueToken
            assertTrue(vm.confirmAdvanceQueue())
            advanceUntilIdle()
            val second = expectMostRecentItem()
            assertEquals("q2", second.mediaId)
            assertEquals(1, second.queue?.currentIndex)
            assertEquals("q3", second.queue?.nextItem?.id)

            // Ending queue clears queue banner cleanly
            vm.endQueue()
            advanceUntilIdle()
            val afterEnd = expectMostRecentItem()
            assertNull(afterEnd.queue)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun manualSelectionAndAutoContinueRouteAudioToTheSameMixedQueue() = runTest {
        for (automatic in listOf(false, true)) {
            val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
            val first = sampleVideoItem(SiteId.R34V, "first")
            val audio = sampleVideoItem(SiteId.of("audio_demo"), "work").copy(kind = MediaKind.AUDIO)
            val session = harness.playbackQueueStore.start("Mixed", "shelf", listOf(first, audio))
            val vm = harness.createViewModel(
                buildRegistry().first,
                initialArgs = PlayerLaunchArgs.fromMediaItem(first, queueToken = session.token),
            )
            val effects = mutableListOf<PlayerSideEffect>()
            vm.uiState.test {
                advanceUntilIdle()
                if (automatic) {
                    vm.updateAutoContinuePreference(true)
                    advanceUntilIdle()
                    harness.playbackPort.simulateEnded()
                    advanceUntilIdle()
                    harness.elapsedMs += PlayerViewModel.AUTO_CONTINUE_COUNTDOWN_MS
                    assertTrue(vm.queueController.evaluateTick())
                } else {
                    assertTrue(vm.selectQueueItem(1))
                }
                advanceUntilIdle()
                assertEquals(first, harness.playbackQueueStore.snapshot()?.currentItem)
                val pending = requireNotNull(vm.pendingQueueNavigation.value)
                vm.deliverQueueNavigation(pending.id) { effects += it }
                vm.deliverQueueNavigation(pending.id) { error("Queue command was already confirmed") }
                assertEquals(listOf(PlayerSideEffect.OpenAudioFromQueue(audio, session.token)),
                    effects.filterIsInstance<PlayerSideEffect.OpenAudioFromQueue>())
                assertTrue(effects.none { it is PlayerSideEffect.OpenGalleryFromQueue })
                assertEquals(audio, harness.playbackQueueStore.snapshot()?.currentItem)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun queueArbitrarySelectionAndRemovalReuseInPlacePlaybackAndProgress() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val q1 = sampleVideoItem(SiteId.R34V, "q-select-1")
        val q2 = sampleVideoItem(SiteId.R34V, "q-select-2")
        val q3 = sampleVideoItem(SiteId.R34V, "q-select-3")
        val session = harness.playbackQueueStore.start("Queue", "shelf", listOf(q1, q2, q3))
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs.fromMediaItem(q1, queueToken = session.token),
        )

        vm.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertEquals(listOf(q1, q2, q3), initial.queue?.items)

            harness.playbackPort.simulatePosition(72_000L)
            assertTrue(vm.selectQueueItem(2))
            // A second request before the new target starts cannot double-switch the source.
            assertFalse(vm.selectQueueItem(0))
            advanceUntilIdle()
            val upcoming = expectMostRecentItem()
            assertEquals("q-select-3", upcoming.mediaId)
            assertEquals(2, upcoming.queue?.currentIndex)
            assertEquals(session.token, upcoming.queue?.token)
            assertEquals(72_000L, harness.historyRepository.getWatchProgress(SiteId.R34V, "q-select-1")?.positionMs)

            // History entries reopen in-place and resume their own persisted progress.
            assertTrue(vm.selectQueueItem(0))
            advanceUntilIdle()
            assertEquals("q-select-1", expectMostRecentItem().mediaId)
            assertEquals(72_000L, harness.playbackPort.onlineLoads.last().startPositionMs)

            assertTrue(vm.selectQueueItem(1))
            advanceUntilIdle()
            assertEquals("q-select-2", expectMostRecentItem().mediaId)

            val loadsBeforeHistoryRemoval = harness.playbackPort.onlineLoads.size
            assertTrue(vm.removeQueueItem(0))
            advanceUntilIdle()
            val afterHistoryRemoval = expectMostRecentItem()
            assertEquals("q-select-2", afterHistoryRemoval.mediaId)
            assertEquals(0, afterHistoryRemoval.queue?.currentIndex)
            assertEquals(listOf("q-select-2", "q-select-3"), afterHistoryRemoval.queue?.items?.map { it.id })
            assertEquals(loadsBeforeHistoryRemoval, harness.playbackPort.onlineLoads.size)

            // Removing current selects its successor with the same token and flushes progress.
            assertTrue(vm.removeQueueItem(0))
            advanceUntilIdle()
            val replacement = expectMostRecentItem()
            assertEquals("q-select-3", replacement.mediaId)
            assertEquals(session.token, replacement.queue?.token)
            assertEquals(0, replacement.queue?.currentIndex)

            val loadsBeforeSoleRemoval = harness.playbackPort.onlineLoads.size
            assertTrue(vm.removeQueueItem(0))
            advanceUntilIdle()
            val afterSoleRemoval = expectMostRecentItem()
            assertNull(afterSoleRemoval.queue)
            assertEquals("q-select-3", afterSoleRemoval.mediaId)
            assertEquals(loadsBeforeSoleRemoval, harness.playbackPort.onlineLoads.size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun queueAutoContinuePersistsCountsDownCancelsAndAdvancesOnlyOnce() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val q1 = sampleVideoItem(SiteId.R34V, "q-auto-1")
        val q2 = sampleVideoItem(SiteId.R34V, "q-auto-2")
        val q3 = sampleVideoItem(SiteId.R34V, "q-auto-3")
        val session = harness.playbackQueueStore.start("Queue", "shelf", listOf(q1, q2, q3))
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs.fromMediaItem(q1, queueToken = session.token),
        )

        vm.uiState.test {
            advanceUntilIdle()
            assertFalse(expectMostRecentItem().queue?.autoContinueEnabled == true)
            assertFalse(harness.preferencesRepository.currentSettings().autoContinueQueue)

            vm.updateAutoContinuePreference(true)
            advanceUntilIdle()
            assertTrue(harness.preferencesRepository.currentSettings().autoContinueQueue)
            harness.playbackPort.simulateEnded()
            advanceUntilIdle()
            val ended = expectMostRecentItem()
            assertTrue(ended.queue?.autoContinueCountdownActive == true)
            assertEquals(PlayerViewModel.AUTO_CONTINUE_COUNTDOWN_MS, ended.queue?.autoContinueRemainingMs)
            assertEquals(5, ended.queue?.autoContinueRemainingSeconds)

            harness.elapsedMs += 2_000L
            assertFalse(vm.queueController.evaluateTick())
            advanceUntilIdle()
            assertEquals(3_000L, expectMostRecentItem().queue?.autoContinueRemainingMs)

            vm.cancelAutoContinueCountdown()
            advanceUntilIdle()
            assertFalse(expectMostRecentItem().queue?.autoContinueCountdownActive == true)
            harness.elapsedMs += 10_000L
            assertFalse(vm.queueController.evaluateTick())
            advanceUntilIdle()
            assertEquals("q-auto-1", vm.uiState.value.mediaId)
            assertEquals(0, harness.playbackQueueStore.snapshot()?.currentIndex)

            // Re-arm on the same ended item, then let the monotonic deadline expire.
            vm.updateAutoContinuePreference(true)
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().queue?.autoContinueCountdownActive == true)
            harness.elapsedMs += PlayerViewModel.AUTO_CONTINUE_COUNTDOWN_MS
            val loadsBeforeAdvance = harness.playbackPort.onlineLoads.size
            assertTrue(vm.queueController.evaluateTick())
            assertFalse(vm.queueController.evaluateTick())
            assertFalse(vm.confirmAdvanceQueue())
            advanceUntilIdle()
            val advanced = expectMostRecentItem()
            assertEquals("q-auto-2", advanced.mediaId)
            assertEquals(1, advanced.queue?.currentIndex)
            assertEquals(loadsBeforeAdvance + 1, harness.playbackPort.onlineLoads.size)

            vm.updateAutoContinuePreference(false)
            advanceUntilIdle()
            assertFalse(harness.preferencesRepository.currentSettings().autoContinueQueue)
            harness.playbackPort.simulateEnded()
            advanceUntilIdle()
            assertFalse(expectMostRecentItem().queue?.autoContinueCountdownActive == true)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun timeBookmarkCrudAndJumpOperateReactively() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-bm", "https://r34v.example/video/v-bm"),
        )

        vm.uiState.test {
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().timeBookmarks.isEmpty())

            // Create two bookmarks out of chronological order -> DAO emits sorted by positionMs ASC
            vm.addTimeBookmark(label = "结尾", groupName = "高能", positionMs = 120_000L)
            vm.addTimeBookmark(label = "开场", groupName = "章节", positionMs = 30_000L)
            advanceUntilIdle()

            val afterAdd = expectMostRecentItem()
            assertEquals(2, afterAdd.timeBookmarks.size)
            assertEquals(30_000L, afterAdd.timeBookmarks[0].positionMs)
            assertEquals("开场", afterAdd.timeBookmarks[0].label)
            assertEquals(120_000L, afterAdd.timeBookmarks[1].positionMs)

            // Update bookmark note & group
            val first = afterAdd.timeBookmarks[0]
            vm.updateTimeBookmark(first, label = "精彩开场", groupName = "收藏节点")
            advanceUntilIdle()
            val afterUpdate = expectMostRecentItem()
            assertEquals("精彩开场", afterUpdate.timeBookmarks[0].label)
            assertEquals("收藏节点", afterUpdate.timeBookmarks[0].groupName)

            // Jump seeks engine to bookmark position
            vm.jumpToTimeBookmark(afterUpdate.timeBookmarks[1])
            assertEquals(120_000L, harness.playbackPort.currentPositionMs())

            // Delete bookmark
            vm.deleteTimeBookmark(first.id)
            advanceUntilIdle()
            val afterDelete = expectMostRecentItem()
            assertEquals(1, afterDelete.timeBookmarks.size)
            assertEquals(120_000L, afterDelete.timeBookmarks.single().positionMs)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun tappingSegmentBookmarkSeeksToAAndStartsTheSavedLoop() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-segment", "https://r34v.example/video/v-segment"),
        )

        vm.uiState.test {
            advanceUntilIdle()
            vm.addTimeBookmark(label = "片段", positionMs = 30_200L, endPositionMs = 43_600L)
            advanceUntilIdle()
            val saved = expectMostRecentItem().timeBookmarks.single()
            assertEquals(43_600L, saved.endPositionMs)
            vm.updateTimeBookmark(saved, label = "已编辑", groupName = "片段")
            advanceUntilIdle()
            val segment = expectMostRecentItem().timeBookmarks.single()
            assertEquals(43_600L, segment.endPositionMs)
            vm.pause()
            vm.jumpToTimeBookmark(segment)

            val engine = harness.playbackPort.state.value
            assertTrue(engine.isPlaying)
            assertEquals(30_200L, engine.positionMs)
            assertEquals(30_200L, engine.loopRange.startMs)
            assertEquals(43_600L, engine.loopRange.endMs)
            harness.playbackPort.simulatePosition(43_600L)
            assertTrue(harness.playbackPort.evaluateLoopTick())
            assertEquals(30_200L, harness.playbackPort.currentPositionMs())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun watchLaterFavoriteDownloadAndTagSubscriptionUpdatePlayerState() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-social", "https://r34v.example/video/v-social"),
        )

        vm.uiState.test {
            advanceUntilIdle()
            val base = expectMostRecentItem()
            assertFalse(base.inWatchLater)
            assertFalse(base.isFavorite)
            assertEquals(2, base.relatedItems.size)

            vm.toggleWatchLater()
            vm.toggleFavorite()
            vm.toggleLike()
            vm.enqueueDownload()
            advanceUntilIdle()

            val updated = expectMostRecentItem()
            assertTrue(updated.inWatchLater)
            assertTrue(updated.isFavorite)
            assertTrue(updated.isLiked)
            assertEquals(1, harness.offlinePort.enqueuedVideos.size)

            val spoilerTag = updated.tags.first { it.tag.slug == "spoiler" }.tag
            vm.toggleTagSubscription(spoilerTag)
            advanceUntilIdle()

            val subscribed = expectMostRecentItem()
            assertTrue(subscribed.tags.first { it.tag.slug == "spoiler" }.isSubscribed)
            assertEquals(updated.relatedItems, subscribed.relatedItems)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun bareDownloadPrefersSiteFileAndExplicitPlaybackKeepsItsMethod() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val streams = sampleStreams("download")
        val native = streams.first().copy(url = "https://cdn.example/file?download=true", isSiteDownload = true)
        val (registry, _) = buildRegistry(r34vDetailHandler = {
            VideoDetail(
                item = sampleVideoItem(id = "download"),
                streams = streams,
                downloadStreams = listOf(streams[1], native),
            )
        })
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "download", "https://r34v.example/video/download"),
        )
        advanceUntilIdle()

        vm.enqueueDownload()
        vm.enqueueDownload(streams.last())
        advanceUntilIdle()

        assertEquals(listOf(native, streams.last()), harness.offlinePort.enqueuedVideos.map { it.second })
    }

    @Test
    fun foregroundTickerPollsOnlyWhileActiveAndStopsImmediatelyWhenCancelled() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-tick", "https://r34v.example/video/v-tick"),
        )
        advanceUntilIdle()

        val tickerJob = launch {
            vm.runForegroundTicker()
        }
        advanceTimeBy(1_100L)
        runCurrent()

        val loopsWhileStarted = harness.playbackPort.loopTickCount
        val stallsWhileStarted = harness.playbackPort.stallTickCount
        assertTrue(loopsWhileStarted > 0)
        assertTrue(stallsWhileStarted > 0)

        // Simulates repeatOnLifecycle(STARTED) cancelling on ON_STOP -> zero background idle polling
        tickerJob.cancel()
        advanceTimeBy(10_000L)
        runCurrent()

        assertEquals(loopsWhileStarted, harness.playbackPort.loopTickCount)
        assertEquals(stallsWhileStarted, harness.playbackPort.stallTickCount)
    }

    @Test
    fun autoFullscreenDefaultsToFalseAndAutoplayNeverEmitsRequestAutoFullscreen() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()

        // Default model & settings have autoFullscreen = false
        assertFalse(PlaybackPreferences().autoFullscreen)
        assertFalse(harness.preferencesRepository.currentSettings().autoFullscreen)

        val vm = harness.createViewModel(registry)
        val collectedEffects = mutableListOf<PlayerSideEffect>()
        val collectJob = launch { vm.sideEffects.collect { collectedEffects += it } }

        // 1. Default settings + autoplay = true -> never emits RequestAutoFullscreen
        vm.open(
            PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "v-auto-default",
                url = "https://r34v.example/video/v-auto-default",
                autoplay = true,
            ),
        )
        advanceUntilIdle()
        harness.playbackPort.simulateVideoSize(1920, 1080)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.playbackPreferences.autoFullscreen)
        assertTrue(collectedEffects.none { it is PlayerSideEffect.RequestAutoFullscreen })

        // 2. Even when autoFullscreen is explicitly enabled globally & per-site, autoplay = true MUST NOT auto-fullscreen
        harness.preferencesRepository.playback.setAutoFullscreen(true)
        harness.preferencesRepository.playback.savePlaybackPreferences(
            PlaybackPreferences(siteId = SiteId.R34V, autoFullscreen = true),
        )
        vm.open(
            PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "v-auto-enabled",
                url = "https://r34v.example/video/v-auto-enabled",
                autoplay = true,
            ),
            forceReload = true,
        )
        advanceUntilIdle()
        harness.playbackPort.simulateVideoSize(1920, 1080)
        advanceUntilIdle()

        assertTrue(collectedEffects.none { it is PlayerSideEffect.RequestAutoFullscreen })

        // 3. Explicit manual play (autoplay = false) with opt-in autoFullscreen = true triggers once after play()
        vm.open(
            PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "v-manual-enabled",
                url = "https://r34v.example/video/v-manual-enabled",
                autoplay = false,
            ),
            forceReload = true,
        )
        advanceUntilIdle()
        harness.playbackPort.simulateVideoSize(1920, 1080)
        advanceUntilIdle()
        // Still paused -> must not jump to fullscreen before user clicks Play
        assertTrue(collectedEffects.none { it is PlayerSideEffect.RequestAutoFullscreen })

        // Manual play triggers one-shot RequestAutoFullscreen(landscape = true)
        vm.play()
        advanceUntilIdle()
        val autoFsEffects = collectedEffects.filterIsInstance<PlayerSideEffect.RequestAutoFullscreen>()
        assertEquals(1, autoFsEffects.size)
        assertTrue(autoFsEffects.single().landscape)

        collectJob.cancel()
    }

    @Test
    fun autoplay_keeps_window_mode() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()

        harness.preferencesRepository.playback.setAutoFullscreen(true)
        harness.preferencesRepository.playback.savePlaybackPreferences(
            PlaybackPreferences(siteId = SiteId.R34V, autoFullscreen = true),
        )

        val vm = harness.createViewModel(registry)
        val collectedEffects = mutableListOf<PlayerSideEffect>()
        val collectJob = launch { vm.sideEffects.collect { collectedEffects += it } }

        vm.open(
            PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "v-autoplay-window-mode",
                url = "https://r34v.example/video/v-autoplay-window-mode",
                autoplay = true,
            ),
        )
        advanceUntilIdle()
        harness.playbackPort.simulateVideoSize(1920, 1080)
        advanceUntilIdle()

        assertTrue(collectedEffects.none { it is PlayerSideEffect.RequestAutoFullscreen })

        collectJob.cancel()
    }

    @Test
    fun cachesDetailTagsUsesCachedTagsForRankingAndUpdatesCustomTranslationLive() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry(
            r34vDetailHandler = { url ->
                val id = url.substringAfterLast('/')
                VideoDetail(
                    item = sampleVideoItem(SiteId.R34V, id, title = "Video $id"),
                    streams = sampleStreams(id),
                    tags = listOf(
                        TagRef(slug = "blonde", label = "blonde"),
                        TagRef(slug = "spoiler", label = "spoiler"),
                    ),
                    related = listOf(
                        sampleVideoItem(SiteId.R34V, "rel-clean", title = "Clean Related"),
                        sampleVideoItem(
                            SiteId.R34V,
                            "rel-tagged",
                            title = "Spoiler Related",
                            tags = listOf(TagRef(slug = "spoiler", label = "spoiler")),
                        ),
                        sampleVideoItem(SiteId.R34V, "rel-cached", title = "Neutral Title"),
                    ),
                )
            },
        )
        harness.mediaTagCacheRepository.upsertTags(
            siteId = SiteId.R34V,
            mediaId = "rel-cached",
            tags = listOf(TagRef(slug = "spoiler", label = "spoiler")),
        )

        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-cache", "https://r34v.example/video/v-cache"),
        )

        vm.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            val rankedIds = initial.relatedItems.map { it.id }
            assertEquals(setOf("rel-tagged", "rel-cached"), rankedIds.take(2).toSet())
            assertEquals("rel-clean", rankedIds.last())

            // Detail tags cached in MediaTagCacheRepository
            val cached = harness.mediaTagCacheRepository.getTags(SiteId.R34V, "v-cache")
            assertTrue(cached.any { it.slug == "blonde" })
            assertTrue(cached.any { it.slug == "spoiler" })

            // Custom Chinese translation edit refreshes UI tags immediately
            val blondeTag = initial.tags.first { it.tag.slug == "blonde" }.tag
            vm.saveCustomTagTranslation(blondeTag, "浅金长发")
            advanceUntilIdle()
            val afterRename = expectMostRecentItem()
            assertEquals("浅金长发", afterRename.tags.first { it.tag.slug == "blonde" }.displayLabel)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `autoplayVideo, backgroundAudioPlayback, incognito skip, track selection and shelf actions behave correctly`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        harness.preferencesRepository.playback.setAutoplayVideo(false)
        harness.preferencesRepository.playback.setBackgroundAudioPlayback(true)
        harness.preferencesRepository.privacy.setIncognitoMode(true)
        val (registry, _) = buildRegistry(
            r34vDetailHandler = {
                VideoDetail(
                    item = sampleVideoItem(SiteId.R34V, "vid-cfg", title = "Config Video"),
                    streams = sampleStreams("vid-cfg"),
                )
            },
        )
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "vid-cfg",
                url = "https://r34v.example/video/vid-cfg",
                autoplay = true,
            ),
        )

        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            // autoplayVideo = false disables initial autoPlay
            assertFalse(harness.playbackPort.onlineLoads.single().autoPlay)
            assertTrue(state.backgroundAudioPlayback)

            // Playing then backgrounding with backgroundAudioPlayback = true keeps playback running
            vm.play()
            vm.onBackgrounded(isInPipMode = false)
            advanceUntilIdle()
            assertTrue(harness.playbackPort.state.value.isPlaying)

            // Incognito skips persisting watch progress
            harness.playbackPort.seekTo(60_000L)
            vm.flushWatchProgress()
            advanceUntilIdle()
            assertNull(harness.historyRepository.getWatchProgress(SiteId.R34V, "vid-cfg"))

            // Audio & subtitle track selection delegates to playback port
            vm.selectAudioTrack(groupIndex = 1, trackIndex = 0)
            vm.selectSubtitleTrack(groupIndex = 2, trackIndex = 1)
            vm.disableSubtitles()
            assertEquals(1 to 0, harness.playbackPort.selectedAudioTrackPair)
            assertEquals(2 to 1, harness.playbackPort.selectedSubtitleTrackPair)
            assertEquals(1, harness.playbackPort.subtitlesDisabledCount)

            // Custom shelf creation adds item
            vm.createShelfAndAdd("夜宵精选")
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().shelves.any { it.shelf.name == "夜宵精选" && it.itemCount == 1 })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `canonical resolvedMediaId synchronizes activeTarget so watch progress persists cleanly`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry(
            r34vDetailHandler = {
                VideoDetail(
                    item = sampleVideoItem(SiteId.R34V, "canonical-900", title = "Canonical Video"),
                    streams = sampleStreams("canonical-900"),
                )
            },
        )
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "slug-alias-900",
                url = "https://r34v.example/video/slug-alias-900",
            ),
        )

        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertEquals("canonical-900", state.mediaId)

            harness.playbackPort.seekTo(45_000L)
            vm.flushWatchProgress()
            advanceUntilIdle()
            val saved = harness.historyRepository.getWatchProgress(SiteId.R34V, "canonical-900")
            assertNotNull(saved)
            assertEquals(45_000L, saved!!.positionMs)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // ---- Review item #4: pause / ON_STOP progress must survive the ExoPlayer thread constraint ----

    @Test
    fun switchingMediaContinuesAfterPreviousProgressCannotBeSaved() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val initial = PlayerLaunchArgs(SiteId.R34V, "first", "https://r34v.example/video/first")
        val vm = harness.createViewModel(buildRegistry().first, initialArgs = initial)
        advanceUntilIdle()
        harness.playbackPort.seekTo(87_000L)
        harness.watchDao.writeError = IllegalStateException("private playback details")
        vm.open(initial.copy(mediaId = "next", url = "https://r34v.example/video/next"))
        advanceUntilIdle()
        assertEquals("next", harness.playbackPort.state.value.mediaId)
        val diagnostic = RavenLog.errors().last { it.tag == "Player" }
        assertEquals("Unable to save previous playback progress (IllegalStateException)", diagnostic.message)
        assertNull(diagnostic.throwable)
    }

    @Test
    fun `pause flushes the exact position even when the player handle cannot be read`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-thread", "https://r34v.example/video/v-thread"),
        )
        advanceUntilIdle()

        // ExoPlayer.currentPosition throws when read off its application thread. The `pause` flush
        // is dispatched on the application scope, so a swallowed exception used to drop this save
        // entirely and leave only the last periodic snapshot (or nothing) behind.
        harness.playbackPort.failDirectPositionReads = true
        harness.playbackPort.seekTo(87_000L)
        vm.pause()
        advanceUntilIdle()

        val saved = harness.historyRepository.getWatchProgress(SiteId.R34V, "v-thread")
        assertNotNull(saved)
        assertEquals(87_000L, saved!!.positionMs)
    }

    @Test
    fun `onBackgrounded while paused still flushes the latest position`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-stop", "https://r34v.example/video/v-stop"),
        )
        advanceUntilIdle()

        harness.playbackPort.seekTo(120_000L)
        // An unavailable direct position read still falls back to the engine snapshot.
        harness.playbackPort.failDirectPositionReads = true
        vm.onBackgrounded(isInPipMode = false)
        advanceUntilIdle()

        val saved = harness.historyRepository.getWatchProgress(SiteId.R34V, "v-stop")
        assertNotNull(saved)
        assertEquals(120_000L, saved!!.positionMs)
    }

    @Test
    fun `background pause checkpoint survives engine release and is used when reopening`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val args = PlayerLaunchArgs(SiteId.R34V, "v-bg-resume", "https://r34v.example/video/v-bg-resume")
        val vm = harness.createViewModel(registry, initialArgs = args)
        advanceUntilIdle()

        val checkpoint = vm.backgroundProgressCheckpoint()
        harness.playbackPort.seekTo(45_000L)
        checkpoint(false)
        advanceUntilIdle()
        assertEquals(45_000L, harness.historyRepository.getWatchProgress(args.siteId, args.mediaId)?.positionMs)

        // A sub-threshold delta still has to be saved on pause, even if the service loses its engine.
        harness.playbackPort.seekTo(45_500L)
        harness.playbackPort.pause()
        checkpoint(true)
        harness.playbackPort.release()
        advanceUntilIdle()

        harness.createViewModel(registry, initialArgs = args)
        advanceUntilIdle()
        assertEquals(45_500L, harness.playbackPort.currentPositionMs())
    }

    @Test
    fun `periodic progress save keeps writing when direct position reads are unavailable`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-periodic", "https://r34v.example/video/v-periodic"),
        )
        advanceUntilIdle()

        harness.playbackPort.failDirectPositionReads = true
        harness.playbackPort.seekTo(150_000L)
        val tickerJob = launch { vm.runForegroundTicker() }
        advanceTimeBy(PlayerViewModel.PROGRESS_SAVE_INTERVAL_MS + 200L)
        runCurrent()

        val saved = harness.historyRepository.getWatchProgress(SiteId.R34V, "v-periodic")
        assertNotNull(saved)
        assertEquals(150_000L, saved!!.positionMs)
        tickerJob.cancel()
    }

    // ---- Review item #8: bookmark capture must not rely on the frozen structural position ----

    @Test
    fun `bookmark captured after controls hide records the live position instead of zero`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-bm", "https://r34v.example/video/v-bm"),
        )
        advanceUntilIdle()

        // Position advanced well past zero while the controls overlay is not collecting
        // `progressState` (WhileSubscribed freezes at its last value once nothing subscribes).
        harness.playbackPort.seekTo(96_000L)

        // What the sheet/settings path reads: the structural state keeps positionMs at 0.
        assertEquals(0L, vm.structuralUiState.value.positionMs)
        // What must be used instead: the authoritative live position.
        assertEquals(96_000L, vm.currentPlaybackPositionMs())

        vm.addTimeBookmark(label = "精彩片段")
        advanceUntilIdle()

        val bookmarks = harness.bookmarkRepository.observeTimeBookmarks().first()
        assertEquals(1, bookmarks.size)
        assertEquals(96_000L, bookmarks.single().positionMs)
    }

    @Test
    fun `addTimeBookmark explicit position still wins over the live read`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-bm2", "https://r34v.example/video/v-bm2"),
        )
        advanceUntilIdle()

        harness.playbackPort.seekTo(20_000L)
        vm.addTimeBookmark(label = "A 点", positionMs = 55_500L)
        advanceUntilIdle()

        val bookmarks = harness.bookmarkRepository.observeTimeBookmarks().first()
        assertEquals(55_500L, bookmarks.single().positionMs)
    }

    // ---- Review item #10: background audio must still honour the sleep deadline ----

    @Test
    fun `sleep timer pauses playback while the app stays backgrounded with background audio`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher, elapsedMs = 1_000L)
        harness.preferencesRepository.playback.setBackgroundAudioPlayback(true)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-bg-sleep", "https://r34v.example/video/v-bg-sleep"),
        )
        advanceUntilIdle()
        assertTrue(harness.playbackPort.state.value.isPlaying)

        assertTrue(vm.setSleepTimerMinutes(1))
        harness.playbackPort.seekTo(30_000L)

        // App leaves the foreground: the STARTED-scoped ticker stops, playback continues because
        // background audio is enabled, and the deadline watcher takes over.
        vm.onBackgrounded(isInPipMode = false)
        runCurrent()
        assertTrue(harness.playbackPort.state.value.isPlaying)

        // Deadline passes while the screen is still in the background.
        harness.elapsedMs += 61_000L
        advanceTimeBy(PlayerViewModel.BACKGROUND_SLEEP_TIMER_POLL_MS + 1_000L)
        advanceUntilIdle()

        assertFalse(harness.playbackPort.state.value.isPlaying)
        val saved = harness.historyRepository.getWatchProgress(SiteId.R34V, "v-bg-sleep")
        assertNotNull(saved)
        assertEquals(30_000L, saved!!.positionMs)
    }

    @Test
    fun `cancelling the sleep timer in the background leaves playback running`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher, elapsedMs = 1_000L)
        harness.preferencesRepository.playback.setBackgroundAudioPlayback(true)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-bg-cancel", "https://r34v.example/video/v-bg-cancel"),
        )
        advanceUntilIdle()

        assertTrue(vm.setSleepTimerMinutes(1))
        vm.onBackgrounded(isInPipMode = false)
        runCurrent()

        vm.cancelSleepTimer()
        harness.elapsedMs += 120_000L
        advanceTimeBy(PlayerViewModel.BACKGROUND_SLEEP_TIMER_POLL_MS + 1_000L)
        advanceUntilIdle()

        assertTrue(harness.playbackPort.state.value.isPlaying)
    }

    @Test
    fun `foreground resume disarms the background watcher so it cannot double-evaluate`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher, elapsedMs = 1_000L)
        harness.preferencesRepository.playback.setBackgroundAudioPlayback(true)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-bg-resume", "https://r34v.example/video/v-bg-resume"),
        )
        advanceUntilIdle()

        assertTrue(vm.setSleepTimerMinutes(1))
        vm.onBackgrounded(isInPipMode = false)
        runCurrent()

        // Back in STARTED: runForegroundTicker disarms the fallback and owns the deadline again.
        val tickerJob = launch { vm.runForegroundTicker() }
        runCurrent()
        harness.elapsedMs += 61_000L
        advanceTimeBy(PlayerViewModel.STALL_AND_SLEEP_TICK_MS + 100L)
        runCurrent()

        assertFalse(harness.playbackPort.state.value.isPlaying)
        tickerJob.cancel()
        advanceUntilIdle()
    }

    @Test
    fun inPlaceSwitchPausesOldSourceAndRetryClearsStaleError() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "a1", "https://r34v.example/video/a1", "Video a1"),
        )
        advanceUntilIdle()
        assertTrue(harness.playbackPort.state.value.isPlaying)

        harness.playbackPort.simulatePlaybackError("Source error")
        vm.open(PlayerLaunchArgs(SiteId.R34V, "b2", "https://r34v.example/video/b2", "Video b2"))
        advanceUntilIdle()
        assertTrue(harness.playbackPort.pauseCalls > 0)

        harness.playbackPort.simulatePlaybackError("Source error")
        vm.retryLoad()
        advanceUntilIdle()
        assertNull(harness.playbackPort.state.value.errorMessage)
        assertTrue(harness.playbackPort.onlineLoads.size >= 2)
    }

    @Test
    fun `decoder error does not trigger expired stream URL refresh`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        var refreshCalls = 0
        val (registry, _) = buildRegistry(
            r34vRefreshHandler = {
                refreshCalls += 1
                sampleStreams("v-dec")
            },
        )
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-dec", "https://r34v.example/video/v-dec"),
        )
        advanceUntilIdle()

        harness.playbackPort.simulatePlaybackError(
            message = "当前设备无法解码该清晰度，试试较低画质",
            errorCode = PlaybackException.ERROR_CODE_DECODING_FAILED,
        )
        advanceUntilIdle()

        assertEquals(0, refreshCalls)
        assertFalse(harness.playbackPort.state.value.hasRefreshedExpiredStream)
    }

    @Test
    fun `structuralUiState ignores position and sleep timer countdown ticks while live flows update`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry()
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-struct", "https://r34v.example/video/v-struct"),
        )
        val structuralEmissions = mutableListOf<PlayerUiState>()
        val collectStructural = launch { vm.structuralUiState.collect { structuralEmissions += it } }
        advanceUntilIdle()

        assertTrue(vm.setSleepTimerMinutes(2))
        advanceUntilIdle()
        val baselineStructuralCount = structuralEmissions.size

        harness.playbackPort.simulatePosition(10_000L)
        harness.elapsedMs += 500L
        assertFalse(vm.evaluateSleepTimerTick())
        advanceUntilIdle()

        harness.playbackPort.simulatePosition(10_150L)
        harness.elapsedMs += 500L
        assertFalse(vm.evaluateSleepTimerTick())
        advanceUntilIdle()

        assertEquals(baselineStructuralCount, structuralEmissions.size)
        assertEquals(0L, vm.structuralUiState.value.positionMs)
        assertEquals(0L, vm.structuralUiState.value.bufferedPositionMs)
        assertEquals(0L, vm.structuralUiState.value.sleepTimer.remainingMs)
        assertTrue(vm.structuralUiState.value.sleepTimer.isActive)
        // uiState.value stays live via DerivedStateFlow even when only structuralUiState is collected.
        assertEquals(10_150L, vm.uiState.value.positionMs)
        assertEquals(119_000L, vm.uiState.value.sleepTimer.remainingMs)

        val collectSleep = launch { vm.sleepTimerState.collect {} }
        advanceUntilIdle()
        assertEquals(119_000L, vm.sleepTimerState.value.remainingMs)

        collectStructural.cancel()
        collectSleep.cancel()
    }

    @Test
    fun `rate limited detail fetch keeps requiresAuth false and suggests switching route`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val (registry, _) = buildRegistry(
            r34vDetailHandler = {
                throw SiteException.RateLimited(
                    retryAfterSeconds = 15L,
                    message = "Rule34Video 已触发限流",
                    siteId = SiteId.R34V,
                )
            },
        )
        val vm = harness.createViewModel(
            registry,
            initialArgs = PlayerLaunchArgs(SiteId.R34V, "v-rl", "https://rule34video.com/video/v-rl/"),
        )
        vm.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertFalse(state.local.requiresAuth)
            val loadError = state.local.loadError
            assertNotNull(loadError)
            assertTrue(loadError!!.contains("限流"))
            assertTrue(loadError.contains("路线") || loadError.contains("节点"))
            cancelAndIgnoreRemainingEvents()
        }
    }
}
