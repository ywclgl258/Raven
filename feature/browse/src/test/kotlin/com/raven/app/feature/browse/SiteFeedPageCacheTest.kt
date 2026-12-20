package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun coldStartChannelAndExploreRenderDiskSwrSnapshotsBeforeNetworkCompletes() = runTest(mainDispatcherRule.dispatcher) {
        val snapDir = Files.createTempDirectory("raven-feed-page-snap").toFile()
        try {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val snapshotStore = FeedPageSnapshotStore(snapDir, clockMs = harness.clock)

            // 1. Warm channel disk snapshot.
            val vmWarm = SiteFeedViewModel(
                route = route,
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                subscriptionRepository = harness.subscriptionRepository,
                dispatchers = harness.dispatchers,
                dependencies = SiteFeedViewModelDependencies(snapshotStore = snapshotStore),
            )
            vmWarm.uiState.test {
                advanceUntilIdle()
                assertEquals(listOf("item_1_1"), expectMostRecentItem().items.map { it.id })
                cancelAndIgnoreRemainingEvents()
            }

            // 2. Cold restart (no memory SiteFeedPageCache) with slow network: disk SWR renders item_1_1 on frame 1!
            val releaseChannel = CompletableDeferred<Unit>()
            val slowPlugin = FakeSitePlugin(
                descriptor = plugin.descriptor,
                feedHandler = {
                    releaseChannel.await()
                    FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, "item_fresh", MediaKind.VIDEO)), hasMore = false)
                },
            )
            val vmCold = SiteFeedViewModel(
                route = route,
                siteRegistry = SiteRegistry(listOf(slowPlugin)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                subscriptionRepository = harness.subscriptionRepository,
                dispatchers = harness.dispatchers,
                dependencies = SiteFeedViewModelDependencies(snapshotStore = snapshotStore),
            )
            vmCold.uiState.test {
                runCurrent()
                val swrState = expectMostRecentItem()
                assertEquals(listOf("item_1_1"), swrState.items.map { it.id })
                assertFalse(swrState.isLoading)
                assertTrue(swrState.isRefreshing)

                releaseChannel.complete(Unit)
                advanceUntilIdle()
                val freshState = expectMostRecentItem()
                assertEquals(listOf("item_fresh"), freshState.items.map { it.id })
                assertFalse(freshState.isRefreshing)
                cancelAndIgnoreRemainingEvents()
            }

            // 3. ExploreFeedLoader also writes and renders disk SWR snapshots on cold start.
            val exploreScope = CoroutineScope(SupervisorJob() + mainDispatcherRule.dispatcher)
            try {
                val registry = SiteRegistry(listOf(plugin))
                val sites = BrowseSiteSelection(registry, null, harness.preferencesRepository, exploreScope)
                val requests = ExploreFeedRequests()
                val key = ExploreLoadKey(
                    siteId = SiteId.R34V,
                    kind = MediaKind.VIDEO,
                    filter = ExploreFilterState(),
                    authEpoch = 0L,
                    isBrowsing = true,
                    requiresAuth = false,
                )
                val warmExplore = ExploreFeedLoader(
                    scope = exploreScope, dispatchers = harness.dispatchers, registry = registry,
                    sites = sites, requests = requests, sessionStore = null,
                    snapshotStore = snapshotStore, preferences = harness.preferencesRepository, clockMs = harness.clock,
                )
                warmExplore.loadIfNeeded(key)
                advanceUntilIdle()
                assertEquals(listOf("item_1_2"), warmExplore.state.value.rawItems.map { it.id })

                val releaseExplore = CompletableDeferred<Unit>()
                val slowRegistry = SiteRegistry(
                    listOf(
                        FakeSitePlugin(
                            descriptor = plugin.descriptor,
                            feedHandler = {
                                releaseExplore.await()
                                FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, "explore_fresh", MediaKind.VIDEO)), hasMore = false)
                            },
                        ),
                    ),
                )
                val coldExplore = ExploreFeedLoader(
                    scope = exploreScope, dispatchers = harness.dispatchers, registry = slowRegistry,
                    sites = BrowseSiteSelection(slowRegistry, null, harness.preferencesRepository, exploreScope),
                    requests = requests, sessionStore = null,
                    snapshotStore = snapshotStore, preferences = harness.preferencesRepository, clockMs = harness.clock,
                )
                coldExplore.loadIfNeeded(key)
                runCurrent()
                assertEquals(listOf("item_1_2"), coldExplore.state.value.rawItems.map { it.id })
                assertTrue(coldExplore.state.value.isRefreshing)

                releaseExplore.complete(Unit)
                advanceUntilIdle()
                assertEquals(
                    "err=${coldExplore.state.value.errorMessage} refreshing=${coldExplore.state.value.isRefreshing}",
                    listOf("explore_fresh"),
                    coldExplore.state.value.rawItems.map { it.id },
                )
                assertFalse(coldExplore.state.value.isRefreshing)

                val unavailable = FakeSitePlugin(
                    descriptor = plugin.descriptor,
                    feedHandler = { throw IOException("offline") },
                )
                val failedRegistry = SiteRegistry(listOf(unavailable))
                val failed = ExploreFeedLoader(
                    scope = exploreScope, dispatchers = harness.dispatchers, registry = failedRegistry,
                    sites = BrowseSiteSelection(failedRegistry, null, harness.preferencesRepository, exploreScope),
                    requests = requests, sessionStore = null,
                    snapshotStore = snapshotStore, preferences = harness.preferencesRepository, clockMs = harness.clock,
                )
                failed.loadIfNeeded(key)
                advanceUntilIdle()
                assertEquals(listOf("explore_fresh"), failed.state.value.rawItems.map { it.id })
                assertFalse(failed.state.value.isRefreshing)
                assertTrue(!failed.state.value.errorMessage.isNullOrBlank())
            } finally {
                exploreScope.cancel()
            }
        } finally {
            snapDir.deleteRecursively()
        }
    }
}
