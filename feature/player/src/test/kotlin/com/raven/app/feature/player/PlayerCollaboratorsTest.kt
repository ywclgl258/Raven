package com.raven.app.feature.player

import com.raven.app.core.media.cast.LanCastDevice
import com.raven.app.core.media.cast.LanCastManager
import com.raven.app.core.media.cast.LanCastSource
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Focused unit tests for the collaborators extracted from [PlayerViewModel] per roadmap §4.1.
 * End-to-end player behavior remains covered by [PlayerViewModelTest].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerCollaboratorsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun harnessSession(harness: PlayerTestHarness) = PlayerSessionState(
        dispatchers = harness.dispatchers,
        applicationScope = null,
        clockMs = harness.clock,
        elapsedRealtimeMs = harness.elapsedClock,
    )

    @Test
    fun stopRevokesLocalCastAndReportsWhenRendererCannotConfirm() = runTest {
        val device = LanCastDevice("tv", "TV", "http://192.168.1.2/control", "", "192.168.1.2")
        val local = MutableStateFlow(PlayerLocalState(activeCastDevice = device))
        val notices = mutableListOf<String>()
        val controller = PlayerCastController(
            castManager = LanCastManager(context = null, lanUrlValidator = { false }),
            scope = this,
            localState = local,
            state = { PlayerUiState() },
            currentStreamUrl = { null },
            fallbackUrl = { null },
            pausePlayback = {},
            message = notices::add,
            currentSource = { LanCastSource.Cached("movie") },
        )
        controller.cast(device)
        controller.stop()
        assertEquals(null, local.value.activeCastDevice)
        advanceUntilIdle()
        assertEquals(listOf("已关闭本地投屏，设备未确认停止播放"), notices)
    }

    @Test
    fun progressPolicyResetsCompletedEntriesAndResumesPartialOnes() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val policy = PlayerProgressPolicy(
            session = harnessSession(harness),
            playback = harness.playbackPort,
            historyRepository = harness.historyRepository,
            preferencesRepository = harness.preferencesRepository,
        )

        val completed = WatchProgress(
            siteId = SiteId.R34V,
            mediaId = "done",
            url = "https://r34v.example/video/done",
            title = "Done",
            positionMs = 290_000L,
            durationMs = 300_000L,
            updatedAt = harness.nowMs,
            completed = true,
        )
        val partial = completed.copy(mediaId = "partial", positionMs = 45_000L, completed = false)

        assertEquals(0L, policy.resumePositionOf(completed))
        assertEquals(45_000L, policy.resumePositionOf(partial))
        assertEquals(0L, policy.resumePositionOf(null))
    }

    @Test
    fun mediaLoaderNormalizesLegacyLocalUrisWithoutABookLookup() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val session = harnessSession(harness)
        val library = PlayerLibraryCoordinator(
            session = session,
            offline = harness.offlinePort,
            playback = harness.playbackPort,
            favorites = harness.favoriteRepository,
            shelves = harness.shelfRepository,
            bookmarks = harness.bookmarkRepository,
            blockedTerms = harness.blockedTermsRepository,
            likes = harness.likeRepository,
            subscriptions = harness.subscriptionRepository,
            mediaTagCache = harness.mediaTagCacheRepository,
            tagDictionaryRepository = harness.tagDictionaryRepository,
            tagDictionary = harness.tagDictionary,
            preferences = harness.preferencesRepository,
        )
        val loader = PlayerMediaLoader(
            session = session,
            siteRegistry = SiteRegistry(emptyList()),
            playback = harness.playbackPort,
            offline = harness.offlinePort,
            preferencesRepository = harness.preferencesRepository,
            progress = PlayerProgressPolicy(
                session = session,
                playback = harness.playbackPort,
                historyRepository = harness.historyRepository,
                preferencesRepository = harness.preferencesRepository,
            ),
            library = library,
        )

        val bookId = "a".repeat(64)
        val normalized = loader.normalizeArgs(
            PlayerLaunchArgs(
                siteId = SiteId.R34V,
                mediaId = "stale",
                url = "r34local://$bookId/video.mp4",
            ),
        )

        assertEquals(SiteId.LOCAL, normalized.siteId)
        assertEquals(bookId, normalized.mediaId)
    }

    @Test
    fun libraryCoordinatorOwnsTagMatchingAndPersonalBindings() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val session = harnessSession(harness)
        session.bindScope(this)
        val library = PlayerLibraryCoordinator(
            session = session,
            offline = harness.offlinePort,
            playback = harness.playbackPort,
            favorites = harness.favoriteRepository,
            shelves = harness.shelfRepository,
            bookmarks = harness.bookmarkRepository,
            blockedTerms = harness.blockedTermsRepository,
            likes = harness.likeRepository,
            subscriptions = harness.subscriptionRepository,
            mediaTagCache = harness.mediaTagCacheRepository,
            tagDictionaryRepository = harness.tagDictionaryRepository,
            tagDictionary = harness.tagDictionary,
            preferences = harness.preferencesRepository,
        )

        assertTrue(library.matchesBlockedTerm(TagRef(slug = "3d", label = "3D 动画"), "3d"))
        assertFalse(library.matchesBlockedTerm(TagRef(slug = "3d", label = "3D 动画"), "完全无关"))

        session.activeTarget.value = PlayerLaunchArgs(
            siteId = SiteId.R34V,
            mediaId = "v-bind",
            url = "https://r34v.example/video/v-bind",
            title = "Bindings",
        )
        library.toggleFavorite()
        advanceUntilIdle()

        val bindings = library.bindings.first { it.isFavorite }
        assertTrue(bindings.isFavorite)
        assertFalse(bindings.inWatchLater)
    }
}
