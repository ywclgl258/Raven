package com.raven.app.feature.player

import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerOriginReplayTest {
    @get:Rule val main = MainDispatcherRule()

    @Test fun fullStateDoesNotReplayAfterAccountSwitch() = checkReplay { it.uiState }
    @Test fun structuralStateDoesNotReplayAfterAccountSwitch() = checkReplay { it.structuralUiState }

    @Test fun publicLaunchKeepsPlaybackThroughResubscription() = checkReplay(account = false) { it.structuralUiState }

    private fun checkReplay(
        account: Boolean = true,
        flow: (PlayerViewModel) -> StateFlow<PlayerUiState>,
    ) = runTest(main.dispatcher) {
        val site = SiteId.HANIME1
        val sessions = InMemorySiteSessionStore()
        sessions.saveSecret(site, "fixture", "A")
        val card = sampleVideoItem(site, "123")
        val plugin = FakeVideoSitePlugin(
            sampleVideoDescriptor(site).copy(sections = listOf(
                SiteSectionSpec("saves", "稍后再看", requiresAuth = true, accountList = SiteAccountList.WATCH_LATER),
            )),
            detailHandler = { VideoDetail(card, streams = sampleStreams()) },
        )
        val plain = PlayerLaunchArgs.fromMediaItem(card)
        val args = if (account) plain.fromAccountWatchLater(sessions.authEpoch(site)) else plain
        val vm = PlayerTestHarness(main.dispatcher).createViewModel(SiteRegistry(listOf(plugin)), args, sessions)
        val state = flow(vm)
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { state.collect {} }
        runCurrent()
        assertEquals(account, state.value.fromAccountWatchLater)
        collector.cancel()
        runCurrent()
        advanceTimeBy(12_000)
        runCurrent()
        if (!account) assertEquals(card.id, state.value.mediaId)
        sessions.clearSite(site)
        sessions.saveSecret(site, "fixture", "B")
        runCurrent()
        val resumed = mutableListOf<PlayerUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { state.toList(resumed) }
        runCurrent()
        assertTrue(resumed.none { it.fromAccountWatchLater || it.local.watchLaterOriginEpoch != null || it.launchArgs?.watchLaterEpoch != null })
        assertEquals(card.id, resumed.last().mediaId)
        assertEquals(listOf(card.url), plugin.detailRequests)
    }
}
