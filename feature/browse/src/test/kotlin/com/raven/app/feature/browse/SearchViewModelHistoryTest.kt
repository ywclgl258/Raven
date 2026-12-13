package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.database.dao.SearchHistoryDao
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelHistoryTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `cross-site history is stored under GLOBAL and incognito never writes it`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val repository = harness.searchHistoryRepository
        harness.preferencesRepository.sites.setActiveSiteId(SiteId.R34V)
        val vm = harness.viewModel(searchableSite(SiteId.R34V))

        vm.setMode(SearchMode.CROSS_SITE)
        vm.updateQuery("cross query")
        vm.submitSearch()
        advanceUntilIdle()

        assertEquals(listOf("cross query"), repository.observeBySite(SiteId.GLOBAL).first().map { it.query })
        assertTrue(repository.observeBySite(SiteId.R34V).first().isEmpty())

        harness.preferencesRepository.privacy.setIncognitoMode(true)
        harness.nowMs += 1_000L
        vm.updateQuery("secret cross query")
        vm.submitSearch()
        advanceUntilIdle()

        assertEquals(listOf("cross query"), repository.observeBySite(SiteId.GLOBAL).first().map { it.query })
        assertTrue(repository.observeBySite(SiteId.R34V).first().isEmpty())
    }

    @Test
    fun `history is ordered and capped within the rendered site or cross search`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val repository = harness.searchHistoryRepository
        harness.preferencesRepository.sites.setActiveSiteId(SiteId.R34V)
        repository.recordSearch(SiteId.R34V, "older")
        harness.nowMs++
        repository.recordSearch(SiteId.R34V, "shared")
        harness.nowMs++
        repository.recordSearch(SiteId.R34V, "shared", SearchScope.TAG)
        repository.recordSearch(SiteId.NHENTAI, "shared")
        repeat(31) { index ->
            harness.nowMs++
            repository.recordSearch(SiteId.GLOBAL, "cross $index")
        }
        val vm = harness.viewModel(searchableSite(SiteId.R34V), searchableSite(SiteId.NHENTAI))

        vm.uiState.test {
            advanceUntilIdle()
            val single = expectMostRecentItem().searchHistory
            assertEquals(listOf("shared", "shared", "older"), single.map { it.query })
            assertEquals(listOf(SearchScope.TAG, SearchScope.ALL, SearchScope.ALL), single.map { it.scope })
            assertTrue(single.all { it.siteId == SiteId.R34V })

            vm.selectActiveSite(SiteId.NHENTAI)
            advanceUntilIdle()
            assertEquals(SiteId.NHENTAI, expectMostRecentItem().searchHistory.single().siteId)
            assertEquals(SiteId.R34V, harness.preferencesRepository.currentSettings().activeSiteId)

            vm.setMode(SearchMode.CROSS_SITE)
            advanceUntilIdle()
            val cross = expectMostRecentItem().searchHistory
            assertEquals((30 downTo 1).map { "cross $it" }, cross.map { it.query })
            assertTrue(cross.all { it.siteId == SiteId.GLOBAL })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `selecting a history entry restores its site and search mode`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val video = searchableSite(SiteId.R34V)
        val comic = searchableSite(SiteId.NHENTAI, MediaKind.COMIC)
        harness.preferencesRepository.sites.setActiveSiteId(video.id)
        harness.searchHistoryRepository.recordSearch(comic.id, "comic restore")
        harness.searchHistoryRepository.recordSearch(SiteId.GLOBAL, "cross restore")
        val vm = harness.viewModel(video, comic, route = RavenRoute.Search(sourceSiteId = video.id.value))

        vm.uiState.test {
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().searchHistory.isEmpty())
            vm.selectActiveSite(comic.id)
            advanceUntilIdle()
            val siteEntry = expectMostRecentItem().searchHistory.single()
            vm.selectActiveSite(video.id)
            vm.selectHistoryEntry(siteEntry)
            advanceUntilIdle()

            val single = expectMostRecentItem()
            assertEquals(SearchMode.SINGLE_SITE, single.mode)
            assertEquals(comic.id, single.activeSite?.id)
            assertEquals(video.id, harness.preferencesRepository.currentSettings().activeSiteId)
            assertEquals("comic restore", single.submittedQuery)
            assertTrue(single.hasSearchedSingleSite)
            assertEquals("comic restore", comic.searchRequests.last().query)

            vm.updateQuery("follow-up")
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals("follow-up", comic.searchRequests.last().query)
            vm.saveCurrentSearch("follow-up")
            advanceUntilIdle()
            val recipe = expectMostRecentItem().savedSearches.single()
            assertEquals(listOf(comic.id), recipe.siteIds)
            vm.selectActiveSite(video.id)
            vm.applySavedSearch(recipe)
            advanceUntilIdle()
            assertEquals(comic.id, expectMostRecentItem().activeSite?.id)
            vm.updateQuery("after recipe")
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals("after recipe", comic.searchRequests.last().query)

            vm.clearQuery()
            vm.setMode(SearchMode.CROSS_SITE)
            advanceUntilIdle()
            val crossEntry = expectMostRecentItem().searchHistory.single()
            vm.setMode(SearchMode.SINGLE_SITE)
            vm.selectHistoryEntry(crossEntry)
            advanceUntilIdle()

            val cross = expectMostRecentItem()
            assertEquals(SearchMode.CROSS_SITE, cross.mode)
            assertEquals("cross restore", cross.submittedQuery)
            assertTrue(cross.hasSearchedCrossSite)
            assertTrue(video.searchRequests.any { it.query == "cross restore" })
            assertTrue(comic.searchRequests.any { it.query == "cross restore" })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `clearing captured history scopes leaves other histories intact during a delayed site switch`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val repository = harness.searchHistoryRepository
        val video = searchableSite(SiteId.R34V)
        val comic = searchableSite(SiteId.NHENTAI, MediaKind.COMIC)
        harness.preferencesRepository.sites.setActiveSiteId(video.id)
        listOf(video.id, comic.id, SiteId.GLOBAL).forEach { repository.recordSearch(it, "shared") }
        val releaseComicHistory = CompletableDeferred<Unit>()
        val dao = object : SearchHistoryDao by harness.searchHistoryDao {
            override fun observeBySite(siteId: String, limit: Int) =
                harness.searchHistoryDao.observeBySite(siteId, limit).onStart {
                    if (siteId == comic.id.value) releaseComicHistory.await()
                }
        }
        val vm = harness.viewModel(video, comic, searchHistory = SearchHistoryRepository(dao, harness.transactionRunner))
        val states = mutableListOf<SearchUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { states += it } }

        vm.setMode(SearchMode.CROSS_SITE)
        advanceUntilIdle()
        val crossScope = states.last().searchHistory.single().siteId
        assertEquals(SiteId.GLOBAL, crossScope)
        vm.setMode(SearchMode.SINGLE_SITE)
        vm.clearSiteHistory(crossScope)
        advanceUntilIdle()
        assertEquals(setOf(video.id, comic.id), repository.observeAll().first().map { it.siteId }.toSet())

        val videoScope = states.last().searchHistory.single().siteId
        assertEquals(video.id, videoScope)
        vm.selectActiveSite(comic.id)
        advanceUntilIdle()
        assertEquals(comic.id, states.last().activeSite?.id)
        assertTrue(states.last().searchHistory.isEmpty())
        vm.clearSiteHistory(videoScope)
        releaseComicHistory.complete(Unit)
        advanceUntilIdle()

        assertEquals(comic.id, states.last().searchHistory.single().siteId)
        assertEquals(listOf(comic.id), repository.observeAll().first().map { it.siteId })
        assertTrue(states.all { state ->
            val displayedSiteId = if (state.mode == SearchMode.CROSS_SITE) SiteId.GLOBAL else state.activeSite?.id
            state.searchHistory.all { it.siteId == displayedSiteId }
        })
    }

    @Test
    fun `gallery-sourced single-site search targets source site instead of active site`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val active = searchableSite(SiteId.R34V)
        val source = searchableSite(SiteId.NHENTAI, MediaKind.COMIC)
        harness.preferencesRepository.sites.setActiveSiteId(active.id)
        val route = RavenRoute.Search(initialQuery = "tagB", sourceSiteId = source.id.value)
        val vm = harness.viewModel(active, source, route = route)

        vm.uiState.test {
            advanceUntilIdle()
            assertEquals("tagB", source.searchRequests.single().query)
            assertTrue(active.searchRequests.isEmpty())
            assertEquals(source.id, expectMostRecentItem().searchHistory.single().siteId)
            val repository = harness.searchHistoryRepository
            assertEquals("tagB", repository.observeBySite(source.id).first().single().query)
            assertTrue(repository.observeBySite(active.id).first().isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `switching sites keeps a submitted query in results and never submits a draft`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val first = searchableSite(SiteId.R34V)
        val release = CompletableDeferred<Unit>()
        val second = delayedSite(release)
        harness.preferencesRepository.sites.setActiveSiteId(first.id)
        val vm = harness.viewModel(first, second, route = RavenRoute.Search(initialQuery = "confirmed"))
        val states = mutableListOf<SearchUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { states += it } }
        advanceUntilIdle()
        assertEquals(first.id, states.last().singleSiteItems.single().siteId)
        vm.selectActiveSite(first.id)
        advanceUntilIdle()
        assertEquals(1, first.searchRequests.size)
        assertTrue(states.last().hasSearchedSingleSite)

        states.clear()
        vm.selectActiveSite(second.id)
        advanceUntilIdle()
        assertEquals("confirmed", second.searchRequests.single().query)
        assertTrue(states.last().singleSiteLoading)
        assertTrue(states.all { it.hasSearchedSingleSite && it.singleSiteItems.isEmpty() })
        assertTrue(second.feedRequests.isEmpty() && second.homeRequests.isEmpty())
        vm.selectActiveSite(first.id)
        advanceUntilIdle()
        release.complete(Unit)
        advanceUntilIdle()
        assertEquals(first.id, states.last().singleSiteItems.single().siteId)
        assertTrue(states.all { it.hasSearchedSingleSite && it.singleSiteItems.all { item -> item.siteId == first.id } })

        vm.updateQuery("draft")
        vm.selectActiveSite(second.id)
        advanceUntilIdle()
        assertEquals("draft", states.last().query)
        assertEquals("", states.last().submittedQuery)
        assertEquals(1, second.searchRequests.size)
        assertTrue(!states.last().hasSearchedSingleSite)
    }

    @Test
    fun `late sites append without displacing earlier relevance results`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val release = CompletableDeferred<Unit>()
        val slow = delayedSite(release)
        val fast = searchableSite(SiteId.R34V)
        harness.preferencesRepository.sites.setActiveSiteId(slow.id)
        val vm = harness.viewModel(slow, fast, route = RavenRoute.Search(crossSite = true, initialQuery = "test"))
        vm.uiState.test {
            advanceUntilIdle()
            val early = expectMostRecentItem().crossSiteMediaItems
            assertEquals(listOf(fast.id), early.map { it.siteId })
            release.complete(Unit)
            advanceUntilIdle()
            val complete = expectMostRecentItem().crossSiteMediaItems
            assertEquals(listOf(fast.id, slow.id), complete.map { it.siteId })
            assertTrue(slow.feedRequests.isEmpty() && slow.homeRequests.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `adding a new source only requests its missing results for a confirmed search`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val first = searchableSite(SiteId.R34V)
        val second = searchableSite(SiteId.IWARA)
        harness.preferencesRepository.sites.setCrossSearchSiteIds(listOf(first.id))
        val vm = harness.viewModel(first, second, route = RavenRoute.Search(crossSite = true, initialQuery = "first"))
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(listOf(first.id), expectMostRecentItem().crossSiteMediaItems.map { it.siteId })
            vm.applyCrossSearchSites(listOf(first.id, second.id))
            advanceUntilIdle()
            assertEquals(listOf(first.id, second.id), expectMostRecentItem().crossSiteMediaItems.map { it.siteId })
            assertEquals(1, first.searchRequests.size)
            assertEquals("first", second.searchRequests.single().query)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun delayedSite(release: CompletableDeferred<Unit>) = FakeSitePlugin(
        descriptor = searchableSite(SiteId.IWARA).descriptor,
        feedHandler = { FeedPage(items = emptyList()) },
        searchHandler = {
            release.await()
            FeedPage(items = listOf(sampleMediaItem(it.siteId, "delayed", MediaKind.VIDEO)))
        },
    )

    private fun BrowseTestHarness.viewModel(
        vararg plugins: FakeSitePlugin,
        route: RavenRoute.Search = RavenRoute.Search(),
        searchHistory: SearchHistoryRepository = searchHistoryRepository,
    ) = SearchViewModel(
        initialRoute = route,
        dependencies = SearchViewModelDependencies(
            siteRegistry = SiteRegistry(plugins.asList()),
            preferencesRepository = preferencesRepository,
            searchHistoryRepository = searchHistory,
            subscriptionRepository = subscriptionRepository,
            historyRepository = historyRepository,
            shelfRepository = shelfRepository,
            dispatchers = dispatchers,
        ),
    )

    private fun searchableSite(siteId: SiteId, kind: MediaKind = MediaKind.VIDEO) = FakeSitePlugin(
        descriptor = SiteDescriptor(siteId, siteId.value, primaryKind = kind, defaultHost = "${siteId.value}.example"),
        searchHandler = { request -> FeedPage(items = listOf(sampleMediaItem(siteId, "result-${request.query}", kind))) },
    )
}
