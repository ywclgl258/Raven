package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.database.dao.WatchProgressDao
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowsePendingHistoryTest {
    @get:Rule val main = MainDispatcherRule()
    private val harness = BrowseTestHarness(main.dispatcher)
    private val site = SiteId.R34V
    private val item = sampleMediaItem(site, "first")
    private val plugin = FakeSitePlugin(
        descriptor = SiteDescriptor(site, "Video", primaryKind = MediaKind.VIDEO, defaultHost = "video.invalid"),
        homeHandler = { HomeFeed(site, primaryFeedPage = FeedPage(listOf(item))) },
        feedHandler = { FeedPage(listOf(item)) },
        searchHandler = { FeedPage(listOf(item)) },
    )
    private val registry = SiteRegistry(listOf(plugin))
    private val readsAllowed = CompletableDeferred<Unit>()
    private val history = HistoryRepository(
        object : WatchProgressDao by harness.watchDao {
            override fun observeBySite(siteId: String) =
                harness.watchDao.observeBySite(siteId).onStart { readsAllowed.await() }

            override fun observeAll() = harness.watchDao.observeAll().onStart { readsAllowed.await() }
        },
        harness.readingDao,
        harness.transactionRunner,
    )

    private suspend fun seedProgress() {
        harness.preferencesRepository.sites.setActiveSiteId(site)
        history.saveWatchProgress(
            WatchProgress(site, item.id, item.url, item.title, positionMs = 5_000, durationMs = 20_000, updatedAt = harness.nowMs),
        )
    }

    @Test
    fun homeResumesWithRetainedFeedWhileHistoryIsBusy() = runTest(main.dispatcher) {
        seedProgress()
        val key = HomeViewModel.homePositionKey(site, ComicLanguage.ALL)
        val anchor = BrowsePosition(key, site, "saved", throughPage = 3, updatedAt = harness.nowMs)
        harness.browsePositionRepository.save(anchor)
        val home = HomeViewModel(
            registry, harness.preferencesRepository, history, harness.favoriteRepository,
            harness.shelfRepository, harness.browsePositionRepository, harness.dispatchers,
        )
        home.uiState.test {
            runCurrent()
            assertEquals(listOf(item), expectMostRecentItem().primaryItems)
            home.saveBrowsePosition(item.id, throughPage = 1)
            advanceTimeBy(BROWSE_POSITION_DEBOUNCE_MS + 1)
            assertEquals(anchor, harness.browsePositionRepository.get(key))
        }
        advanceTimeBy(6_000)
        home.uiState.test {
            runCurrent()
            assertEquals(listOf(item), expectMostRecentItem().primaryItems)
            readsAllowed.complete(Unit)
            runCurrent()
            val loaded = expectMostRecentItem()
            assertEquals(anchor, loaded.restoredPosition)
            assertEquals(0.25f, loaded.watchProgressMap[item.id])
            assertEquals(1, plugin.homeRequests.size)
        }
    }

    @Test
    fun exploreShowsChannelsAndResultsBeforeHistoryArrives() = runTest(main.dispatcher) {
        seedProgress()
        val explore = ExploreViewModel(
            registry, harness.preferencesRepository, history, harness.shelfRepository, harness.dispatchers,
        )
        explore.uiState.test {
            runCurrent()
            assertEquals(site, expectMostRecentItem().activeSite?.id)
            explore.openResults()
            runCurrent()
            assertEquals(listOf(item), expectMostRecentItem().items)
            readsAllowed.complete(Unit)
            runCurrent()
            assertEquals(0.25f, expectMostRecentItem().watchProgressMap[item.id])
            assertEquals(1, plugin.feedRequests.size)
        }
    }

    @Test
    fun searchResolvesSitesBeforeHistoryArrives() = runTest(main.dispatcher) {
        seedProgress()
        val search = SearchViewModel(
            dependencies = SearchViewModelDependencies(
                registry, harness.preferencesRepository, harness.searchHistoryRepository,
                harness.subscriptionRepository, history, harness.shelfRepository, harness.dispatchers,
            ),
        )
        search.uiState.test {
            runCurrent()
            val state = expectMostRecentItem()
            assertFalse(state.resolvingSites)
            assertEquals(site, state.activeSite?.id)
            assertEquals(listOf(item), state.hotWorksRanking)
            readsAllowed.complete(Unit)
            runCurrent()
            assertEquals(0.25f, expectMostRecentItem().watchProgressMap[item.compositeKey])
        }
    }
}
