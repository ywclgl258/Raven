package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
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
import com.raven.app.core.database.repository.observeSavedSearches
import com.raven.app.core.database.repository.saveSavedSearch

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
        harness.preferencesRepository.sites.setActiveSiteId(video)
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
        harness.preferencesRepository.sites.setActiveSiteId(otherSource.id)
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
            assertEquals(otherSource.id, harness.preferencesRepository.currentSettings().activeSiteId)
            assertTrue(single.hasSearchedSingleSite)
            assertEquals("one source", single.submittedQuery)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun BrowseTestHarness.viewModel(
        plugins: List<FakeSitePlugin>,
        route: RavenRoute.Search = RavenRoute.Search(),
    ) = SearchViewModel(
        initialRoute = route,
        dependencies = SearchViewModelDependencies(
            siteRegistry = SiteRegistry(plugins),
            preferencesRepository = preferencesRepository,
            searchHistoryRepository = searchHistoryRepository,
            subscriptionRepository = subscriptionRepository,
            historyRepository = historyRepository,
            shelfRepository = shelfRepository,
            dispatchers = dispatchers,
        ),
    )

    private fun searchableSite(siteId: SiteId) = FakeSitePlugin(
        descriptor = SiteDescriptor(siteId, siteId.value, primaryKind = MediaKind.VIDEO, defaultHost = "${siteId.value}.example"),
        searchHandler = { FeedPage(emptyList()) },
    )

    private fun searchableComic(siteId: SiteId) = FakeSitePlugin(
        descriptor = SiteDescriptor(
            siteId, siteId.value, primaryKind = MediaKind.COMIC, defaultHost = "${siteId.value}.example",
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
            supportedFilters = setOf(AdvancedFilterField.LANGUAGE),
        ),
        supportedSearchSortsProvider = { listOf(FeedSort.NEWEST, FeedSort.POPULAR) },
        searchHandler = { FeedPage(emptyList()) },
    )

    @Test
    fun `blank search from site functions submits against its source even when another site is active`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val active = searchableSite(SiteId.R34V)
        val source = searchableSite(SiteId.NHENTAI)
        harness.preferencesRepository.sites.setActiveSiteId(active.id)
        val vm = harness.viewModel(listOf(active, source), RavenRoute.Search(sourceSiteId = source.id.value))

        vm.updateQuery("source query")
        vm.submitSearch()
        advanceUntilIdle()

        assertEquals("source query", source.searchRequests.single().query)
        assertTrue(active.searchRequests.isEmpty())
    }

    @Test
    fun `filter-only recipe opened from subscriptions submits the same request as the search shortcut`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val target = searchableComic(SiteId.NHENTAI)
        val other = searchableSite(SiteId.R34V)
        val recipe = harness.subscriptionRepository.saveSavedSearch(
            SavedSearch(
                id = "filters", name = "Only filters", siteIds = listOf(target.id),
                scope = SearchScope.TAG, sort = FeedSort.POPULAR, language = ComicLanguage.JAPANESE,
                mediaKind = MediaKind.COMIC,
                filters = AdvancedSearchFilters(publishedFrom = "2024-01-01", publishedTo = "2024-12-31", year = 2024),
            ),
        )
        harness.viewModel(listOf(target, other)).applySavedSearch(recipe, fromMode = SearchMode.SINGLE_SITE)
        advanceUntilIdle()
        val shortcutRequest = target.searchRequests.single()
        target.searchRequests.clear()
        harness.preferencesRepository.sites.setActiveSiteId(other.id)

        harness.viewModel(listOf(target, other), RavenRoute.Search(savedSearchId = recipe.id))
        advanceUntilIdle()

        val openedRequest = target.searchRequests.single()
        assertEquals(shortcutRequest, openedRequest)
        assertEquals(null, openedRequest.query)
        assertEquals(recipe.scope, openedRequest.scope)
        assertEquals(recipe.sort, openedRequest.sort)
        assertEquals(recipe.language, openedRequest.language)
        assertEquals(recipe.mediaKind, openedRequest.mediaKind)
        assertEquals(recipe.filters, openedRequest.advancedFilters)
        assertTrue(other.searchRequests.isEmpty())
    }

    @Test
    fun `management restores every saved cross-site source and its filter settings`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val primary = searchableComic(SiteId.NHENTAI)
        val secondary = searchableComic(SiteId.WNACG)
        val excluded = searchableSite(SiteId.R34V)
        val recipe = harness.subscriptionRepository.saveSavedSearch(
            SavedSearch(
                id = "cross", name = "Two sources", query = "portrait",
                siteIds = listOf(primary.id, secondary.id), scope = SearchScope.TAG, sort = FeedSort.POPULAR,
                filters = AdvancedSearchFilters(year = 2024, siteLanguages = mapOf(secondary.id to ComicLanguage.CHINESE)),
            ),
        )

        harness.viewModel(listOf(primary, excluded, secondary), RavenRoute.Search(savedSearchId = recipe.id))
        advanceUntilIdle()

        assertTrue(excluded.searchRequests.isEmpty())
        for (plugin in listOf(primary, secondary)) {
            val request = plugin.searchRequests.single()
            assertEquals(recipe.query, request.query)
            assertEquals(recipe.scope, request.scope)
            assertEquals(recipe.sort, request.sort)
            assertEquals(recipe.filters, request.advancedFilters)
            assertEquals(recipe.filters.siteLanguages[plugin.id] ?: ComicLanguage.ALL, request.language)
        }
    }

    @Test
    fun `management submits a saved language-only search`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val target = searchableComic(SiteId.NHENTAI)
        val recipe = harness.subscriptionRepository.saveSavedSearch(
            SavedSearch("language", "Japanese", siteIds = listOf(target.id), language = ComicLanguage.JAPANESE),
        )

        harness.viewModel(listOf(target), RavenRoute.Search(savedSearchId = recipe.id))
        advanceUntilIdle()

        assertEquals(listOf(ComicLanguage.JAPANESE), target.searchRequests.map { it.language })
    }
}
