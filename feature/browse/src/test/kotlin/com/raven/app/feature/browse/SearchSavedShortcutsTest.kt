package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchSavedShortcutsTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `saved shortcuts follow the rendered site and mode without changing management data`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val video = SiteId.R34V
        val comic = SiteId.NHENTAI
        val repository = harness.subscriptionRepository
        val recipes = listOf(
            SavedSearch("video", "Video", query = "video", siteIds = listOf(video)),
            SavedSearch("comic", "Comic", query = "comic", siteIds = listOf(comic)),
            SavedSearch("cross", "Cross", query = "cross", siteIds = listOf(video, comic)),
        )
        recipes.forEach { repository.saveSavedSearch(it) }
        val legacy = SavedSearch("legacy", "Legacy", query = "legacy", siteIds = emptyList())
        harness.savedSearchDao.upsert(legacy.toEntity())
        val plugins = listOf(searchableSite(video), searchableSite(comic))
        harness.preferencesRepository.setActiveSiteId(video)
        val vm = harness.viewModel(plugins)

        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(setOf("video", "legacy"), expectMostRecentItem().savedSearches.map { it.id }.toSet())
            vm.selectActiveSite(comic)
            advanceUntilIdle()
            assertEquals(setOf("comic", "legacy"), expectMostRecentItem().savedSearches.map { it.id }.toSet())
            vm.setMode(SearchMode.CROSS_SITE)
            advanceUntilIdle()
            assertEquals(listOf("cross"), expectMostRecentItem().savedSearches.map { it.id })
            assertEquals(setOf("video", "comic", "cross", "legacy"), repository.observeSavedSearches().first().map { it.id }.toSet())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a recipe saved with one cross-site source recalls in the mode where it is opened`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val savedSource = searchableSite(SiteId.R34V)
        val otherSource = searchableSite(SiteId.NHENTAI)
        harness.preferencesRepository.setActiveSiteId(otherSource.id)
        val vm = harness.viewModel(listOf(savedSource, otherSource))
        harness.subscriptionRepository.saveSavedSearch(
            SavedSearch("filters", "Only filters", query = "", siteIds = listOf(savedSource.id), filters = AdvancedSearchFilters(year = 2024)),
        )

        vm.uiState.test {
            vm.setMode(SearchMode.CROSS_SITE)
            vm.applyCrossSearchSites(listOf(savedSource.id))
            advanceUntilIdle()
            vm.updateQuery("one source")
            vm.saveCurrentSearch("One source")
            advanceUntilIdle()
            vm.clearQuery()
            advanceUntilIdle()

            val crossDiscovery = expectMostRecentItem()
            assertEquals("", crossDiscovery.query)
            val shortcut = crossDiscovery.savedSearches.single()
            assertEquals(listOf(savedSource.id), shortcut.siteIds)
            vm.applySavedSearch(shortcut, fromMode = crossDiscovery.mode)
            advanceUntilIdle()
            val cross = expectMostRecentItem()
            assertEquals(SearchMode.CROSS_SITE, cross.mode)
            assertTrue(cross.hasSearchedCrossSite)
            assertEquals("one source", cross.submittedQuery)
            assertEquals(listOf(savedSource.id), cross.crossSiteBuckets.map { it.site.id })
            assertTrue(otherSource.searchRequests.isEmpty())

            vm.clearQuery()
            vm.setMode(SearchMode.SINGLE_SITE)
            vm.selectActiveSite(savedSource.id)
            advanceUntilIdle()
            val singleDiscovery = expectMostRecentItem()
            assertTrue(singleDiscovery.savedSearches.any { it.id == "filters" })
            vm.applySavedSearch(singleDiscovery.savedSearches.single { it.id == shortcut.id }, fromMode = singleDiscovery.mode)
            advanceUntilIdle()
            val single = expectMostRecentItem()
            assertEquals(SearchMode.SINGLE_SITE, single.mode)
            assertEquals(savedSource.id, single.activeSite?.id)
            assertTrue(single.hasSearchedSingleSite)
            assertEquals("one source", single.submittedQuery)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun BrowseTestHarness.viewModel(plugins: List<FakeSitePlugin>) = SearchViewModel(
        siteRegistry = SiteRegistry(plugins),
        preferencesRepository = preferencesRepository,
        searchHistoryRepository = searchHistoryRepository,
        subscriptionRepository = subscriptionRepository,
        historyRepository = historyRepository,
        shelfRepository = shelfRepository,
        dispatchers = dispatchers,
    )

    private fun searchableSite(siteId: SiteId) = FakeSitePlugin(
        descriptor = SiteDescriptor(siteId, siteId.value, primaryKind = MediaKind.VIDEO, defaultHost = "${siteId.value}.example"),
        searchHandler = { FeedPage(emptyList()) },
    )
}
