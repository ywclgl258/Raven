package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Re-entering a public channel reuses the pages already loaded instead of refetching them. */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteFeedPageCacheTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private var fetches = 0
    private val plugin = FakeSitePlugin(
        descriptor = SiteDescriptor(
            id = SiteId.R34V, displayName = "Rule34Video", primaryKind = MediaKind.VIDEO, defaultHost = "rule34video.com",
        ),
        feedHandler = { request ->
            fetches++
            FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, "item_${request.page}_$fetches", MediaKind.VIDEO)), hasMore = false)
        },
    )
    private val route = RavenRoute.SiteFeed(siteId = SiteId.R34V.value, section = "latest")

    private suspend fun TestScope.openChannel(harness: BrowseTestHarness, cache: SiteFeedPageCache): List<String> {
        val vm = SiteFeedViewModel(
            route = route,
            siteRegistry = SiteRegistry(listOf(plugin)),
            preferencesRepository = harness.preferencesRepository,
            historyRepository = harness.historyRepository,
            shelfRepository = harness.shelfRepository,
            subscriptionRepository = harness.subscriptionRepository,
            dispatchers = harness.dispatchers,
            dependencies = SiteFeedViewModelDependencies(pageCache = cache),
        )
        var ids = emptyList<String>()
        vm.uiState.test {
            advanceUntilIdle()
            ids = expectMostRecentItem().items.map { it.id }
            cancelAndIgnoreRemainingEvents()
        }
        return ids
    }

    @Test
    fun reopeningAPublicChannelRestoresItWithoutARequest() = runTest(mainDispatcherRule.dispatcher) {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val cache = SiteFeedPageCache(clockMs = harness.clock)
        val first = openChannel(harness, cache)
        val second = openChannel(harness, cache)
        assertEquals(listOf("item_1_1"), first)
        assertEquals(first, second)
        assertEquals(1, fetches)

        harness.nowMs += 11L * 60L * 1_000L
        assertEquals(listOf("item_1_2"), openChannel(harness, cache))
    }

    @Test
    fun incognitoChannelsAreNeverKept() = runTest(mainDispatcherRule.dispatcher) {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val cache = SiteFeedPageCache(clockMs = harness.clock)
        openChannel(harness, cache)
        harness.settingsDataStore.privacy.setSiteIncognito(SiteId.R34V, true)
        openChannel(harness, cache)
        openChannel(harness, cache)
        assertEquals(3, fetches)
    }
}
