package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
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

internal fun BrowseTestHarness.searchViewModel(
    plugins: List<SitePlugin>,
    route: RavenRoute.Search = RavenRoute.Search(),
    homeSearch: HomeSearchContext? = null,
) = SearchViewModel(
    initialRoute = route,
    homeSearch = homeSearch,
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

internal fun mediaSearchSite(search: suspend (FeedRequest) -> FeedPage = { FeedPage(emptyList()) }): FakeSitePlugin {
    val kinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO)
    return FakeSitePlugin(
        descriptor = SiteDescriptor(
            SiteId.IWARA, "Iwara", primaryKind = MediaKind.VIDEO, supportedKinds = kinds, defaultHost = "media.example",
            capabilities = setOf(SiteCapability.SEARCH, SiteCapability.DUAL_MEDIA),
            supportedFilters = setOf(AdvancedFilterField.DURATION),
        ),
        searchKinds = kinds,
        feedHandler = { FeedPage(listOf(sampleMediaItem(it.siteId, "hot"))) },
        searchHandler = search,
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class SearchSavedShortcutsTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test fun initialCrossSiteKindsUseSearchableKindsRatherThanPlayableKinds() = runTest(mainDispatcherRule.dispatcher) {
        val h = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val dual = mediaSearchSite()
        val albums = FakeSitePlugin(
            descriptor = dual.descriptor.copy(id = SiteId.COSERSLOVE, primaryKind = MediaKind.PHOTO, defaultHost = "photo.invalid"),
            searchHandler = { FeedPage(emptyList()) },
        )
        for (kind in listOf(MediaKind.VIDEO, MediaKind.PHOTO)) {
            val route = RavenRoute.Search(crossSite = true, initialMediaKind = kind.name)
            val vm = h.searchViewModel(listOf(dual, albums), route)
            vm.uiState.test {
                advanceUntilIdle()
                val expected = if (kind == MediaKind.VIDEO) setOf(dual.id) else setOf(dual.id, albums.id)
                assertEquals(expected, expectMostRecentItem().selectedCrossSiteIds.toSet())
            }
        }
        val videoRoute = RavenRoute.Search(crossSite = true, initialMediaKind = MediaKind.VIDEO.name)
        h.searchViewModel(listOf(albums), videoRoute).uiState.test {
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().selectedCrossSiteIds.isEmpty())
        }
        assertTrue(albums.searchMediaKinds().isEmpty())
    }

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
        val vm = harness.searchViewModel(plugins)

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
        val vm = harness.searchViewModel(listOf(savedSource, otherSource))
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

    @Test
    fun `gallery save restores from shortcut and management and old records default to video`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val site = mediaSearchSite()
        val other = searchableSite(SiteId.R34V)
        val plugins = listOf(site, other)
        harness.preferencesRepository.sites.setActiveSiteId(site.id)
        val vm = harness.searchViewModel(plugins)
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectMediaKind(MediaKind.PHOTO)
            vm.updateQuery("render")
            vm.saveCurrentSearch("Gallery")
            advanceUntilIdle()
            val saved = expectMostRecentItem().savedSearches.single()
            assertEquals(MediaKind.PHOTO, saved.mediaKind)
            assertTrue(site.searchRequests.isEmpty())
            vm.selectMediaKind(MediaKind.VIDEO)
            vm.applySavedSearch(saved)
            advanceUntilIdle()
            assertEquals(MediaKind.PHOTO, expectMostRecentItem().effectiveMediaKind)
            val request = site.searchRequests.single()
            assertEquals(MediaKind.PHOTO, request.mediaKind)
            vm.applySavedSearch(saved.copy(mediaKind = null))
            advanceUntilIdle()
            assertEquals(MediaKind.VIDEO, expectMostRecentItem().effectiveMediaKind)
            assertEquals(MediaKind.VIDEO, site.searchRequests.last().mediaKind)
            harness.preferencesRepository.sites.setActiveSiteId(other.id)
            val reopened = harness.searchViewModel(plugins, RavenRoute.Search(savedSearchId = saved.id))
            reopened.uiState.test {
                advanceUntilIdle()
                val restored = expectMostRecentItem()
                assertEquals(site.id, restored.activeSite?.id)
                assertEquals(MediaKind.PHOTO, restored.effectiveMediaKind)
                assertEquals(request, site.searchRequests.last())
                assertTrue(other.searchRequests.isEmpty())
                cancelAndIgnoreRemainingEvents()
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `single-source cross shortcuts only show recipes replayable with that source's primary kind`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val site = mediaSearchSite()
        val comic = searchableComic(SiteId.NHENTAI)
        val repository = harness.subscriptionRepository
        harness.preferencesRepository.sites.setActiveSiteId(site.id)
        val vm = harness.searchViewModel(listOf(site, comic))
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectMediaKind(MediaKind.PHOTO)
            vm.updateQuery("render")
            vm.saveCurrentSearch("Gallery")
            advanceUntilIdle()
            val gallery = expectMostRecentItem().savedSearches.single()
            assertEquals(MediaKind.PHOTO, gallery.mediaKind)
            repository.saveSavedSearch(gallery.copy(id = "video", name = "Video", mediaKind = MediaKind.VIDEO))
            repository.saveSavedSearch(gallery.copy(id = "legacy", name = "Legacy", mediaKind = null))
            repository.saveSavedSearch(gallery.copy(id = "multi", name = "Multi", siteIds = listOf(site.id, comic.id)))
            repository.saveSavedSearch(SavedSearch("comic", "Comic", "render", siteIds = listOf(comic.id), mediaKind = MediaKind.COMIC))
            val managed = repository.observeSavedSearches().first()

            vm.clearQuery()
            vm.selectActiveSite(comic.id)
            vm.setMode(SearchMode.CROSS_SITE)
            vm.applyCrossSearchSites(listOf(site.id))
            advanceUntilIdle()
            val cross = expectMostRecentItem()
            assertEquals(comic.id, cross.activeSite?.id)
            assertEquals(listOf(site.id), cross.selectedCrossSiteIds)
            assertEquals(setOf("Video", "Legacy", "Multi"), cross.savedSearches.map { it.name }.toSet())
            vm.applySavedSearch(cross.savedSearches.single { it.id == "video" }, fromMode = cross.mode)
            advanceUntilIdle()
            assertEquals(null, site.searchRequests.single().mediaKind)
            vm.clearQuery()
            vm.applyCrossSearchSites(listOf(comic.id))
            advanceUntilIdle()
            assertEquals(setOf("Comic", "Multi"), expectMostRecentItem().savedSearches.map { it.name }.toSet())
            assertEquals(managed, repository.observeSavedSearches().first())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `cross routing selects sources without forwarding the single site kind to requests or saves`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val site = mediaSearchSite()
        val other = searchableSite(SiteId.R34V)
        harness.preferencesRepository.sites.setActiveSiteId(site.id)
        harness.preferencesRepository.sites.setCrossSearchSiteIds(listOf(other.id))
        val route = RavenRoute.Search(crossSite = true, initialMediaKind = MediaKind.PHOTO.name, initialQuery = "render")
        val vm = harness.searchViewModel(listOf(site, other), route)
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(listOf(site.id), expectMostRecentItem().selectedCrossSiteIds)
            assertEquals(null, site.searchRequests.single().mediaKind)
            vm.setMode(SearchMode.SINGLE_SITE)
            advanceUntilIdle()
            assertEquals(MediaKind.VIDEO, site.searchRequests.last().mediaKind)
            vm.selectMediaKind(MediaKind.PHOTO)
            advanceUntilIdle()
            assertEquals(MediaKind.PHOTO, site.searchRequests.last().mediaKind)
            vm.setMode(SearchMode.CROSS_SITE)
            vm.selectMediaKind(MediaKind.PHOTO)
            vm.saveCurrentSearch("Cross")
            advanceUntilIdle()
            val cross = expectMostRecentItem()
            assertTrue(cross.mediaKinds.isEmpty())
            assertEquals(listOf(site.id), cross.selectedCrossSiteIds)
            assertEquals(null, site.searchRequests.last().mediaKind)
            assertEquals(null, cross.savedSearches.single().mediaKind)
            assertTrue(other.searchRequests.isEmpty())
            assertEquals(listOf(other.id), harness.preferencesRepository.currentSettings().crossSearchSiteIds)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `duration alone cannot submit an empty gallery request but shared filters survive`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val site = mediaSearchSite()
        val vm = harness.searchViewModel(listOf(site))
        vm.uiState.test {
            advanceUntilIdle()
            val duration = AdvancedSearchFilters(minDurationMinutes = 2)
            vm.applyAdvancedFilters(duration, ComicLanguage.ALL)
            advanceUntilIdle()
            assertEquals(duration, site.searchRequests.single().advancedFilters)
            vm.selectMediaKind(MediaKind.PHOTO)
            advanceUntilIdle()
            val gallery = expectMostRecentItem()
            assertTrue(gallery.advancedFilters.isEmpty)
            assertTrue(!gallery.hasSearchedSingleSite && !gallery.canSaveCurrentSearch)
            assertEquals(1, site.searchRequests.size)
            vm.applyAdvancedFilters(AdvancedSearchFilters(publishedFrom = "2025-01-01"), ComicLanguage.ALL)
            advanceUntilIdle()
            vm.selectMediaKind(MediaKind.VIDEO)
            advanceUntilIdle()
            assertEquals(listOf(MediaKind.VIDEO, MediaKind.PHOTO, MediaKind.VIDEO), site.searchRequests.map { it.mediaKind })
            assertEquals("2025-01-01", site.searchRequests.last().advancedFilters.publishedFrom)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun searchableSite(siteId: SiteId) = FakeSitePlugin(
        descriptor = SiteDescriptor(siteId, siteId.value, primaryKind = MediaKind.VIDEO, defaultHost = "${siteId.value}.example"),
        searchHandler = { FeedPage(emptyList()) },
    )

    private fun searchableComic(siteId: SiteId) = FakeSitePlugin(
        descriptor = SiteDescriptor(
            siteId, siteId.value, primaryKind = MediaKind.COMIC, defaultHost = "${siteId.value}.example",
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
            supportedFilters = setOf(AdvancedFilterField.LANGUAGE, AdvancedFilterField.YEAR),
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
        val vm = harness.searchViewModel(listOf(active, source), RavenRoute.Search(sourceSiteId = source.id.value))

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
        harness.searchViewModel(listOf(target, other)).applySavedSearch(recipe, fromMode = SearchMode.SINGLE_SITE)
        advanceUntilIdle()
        val shortcutRequest = target.searchRequests.single()
        target.searchRequests.clear()
        harness.preferencesRepository.sites.setActiveSiteId(other.id)

        harness.searchViewModel(listOf(target, other), RavenRoute.Search(savedSearchId = recipe.id))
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

        harness.searchViewModel(listOf(primary, excluded, secondary), RavenRoute.Search(savedSearchId = recipe.id))
        advanceUntilIdle()

        assertTrue(excluded.searchRequests.isEmpty())
        for (plugin in listOf(primary, secondary)) {
            val requests = plugin.searchRequests
            assertEquals(2, requests.size)
            assertEquals(listOf(recipe.scope, SearchScope.ALL), requests.map { it.scope })
            for (request in requests) {
                assertEquals(recipe.query, request.query)
                assertEquals(recipe.sort, request.sort)
                assertEquals(recipe.filters, request.advancedFilters)
                assertEquals(recipe.filters.siteLanguages[plugin.id] ?: ComicLanguage.ALL, request.language)
            }
        }
    }

    @Test
    fun onlyExplicitSupportedSingleSiteLanguageCanBeSavedWithoutOtherTerms() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val target = searchableComic(SiteId.EHENTAI)
        val other = searchableSite(SiteId.R34V)
        harness.preferencesRepository.sites.setSiteLanguage(target.id, ComicLanguage.CHINESE)
        val vm = harness.searchViewModel(listOf(target, other), RavenRoute.Search(sourceSiteId = target.id.value))
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(ComicLanguage.CHINESE, vm.uiState.value.comicLanguage)
            assertTrue(!vm.uiState.value.canSaveCurrentSearch)
            vm.saveCurrentSearch("implicit")
            vm.applyAdvancedFilters(AdvancedSearchFilters(), ComicLanguage.JAPANESE)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.canSaveCurrentSearch)
            val original = target.searchRequests.single()
            vm.saveCurrentSearch("Japanese")
            advanceUntilIdle()
            val saved = vm.uiState.value.savedSearches.single()
            assertEquals(ComicLanguage.JAPANESE, saved.language)
            vm.clearAdvancedFilters()
            vm.saveCurrentSearch("empty")
            vm.applySavedSearch(saved)
            advanceUntilIdle()
            assertEquals(listOf(original, original), target.searchRequests)
            vm.setMode(SearchMode.CROSS_SITE)
            advanceUntilIdle()
            assertTrue(!vm.uiState.value.canSaveCurrentSearch)
            vm.saveCurrentSearch("cross")
            vm.setMode(SearchMode.SINGLE_SITE)
            vm.selectActiveSite(other.id)
            vm.applyAdvancedFilters(AdvancedSearchFilters(), ComicLanguage.CHINESE, autoSubmit = false)
            advanceUntilIdle()
            assertTrue(!vm.uiState.value.canSaveCurrentSearch)
            vm.saveCurrentSearch("unsupported")
            advanceUntilIdle()
            assertEquals(listOf(saved), harness.subscriptionRepository.observeSavedSearches().first())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun explicitSiteLanguageIsSavedAndReplayedEvenWithoutText() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val target = searchableComic(SiteId.EHENTAI)
        val vm = harness.searchViewModel(listOf(target))
        val unrelated = AdvancedSearchFilters(siteLanguages = mapOf(SiteId.NHENTAI to ComicLanguage.JAPANESE))
        vm.applyAdvancedFilters(unrelated, ComicLanguage.ALL, autoSubmit = false)
        vm.saveCurrentSearch("unrelated")
        val filters = AdvancedSearchFilters(siteLanguages = mapOf(target.id to ComicLanguage.JAPANESE))
        vm.applyAdvancedFilters(filters, ComicLanguage.ALL)
        vm.saveCurrentSearch("Japanese")
        advanceUntilIdle()
        val saved = harness.subscriptionRepository.observeSavedSearches().first().single()
        assertEquals(ComicLanguage.JAPANESE, saved.language)
        vm.applySavedSearch(saved)
        advanceUntilIdle()
        assertEquals(2, target.searchRequests.size)
        assertEquals(target.searchRequests.first(), target.searchRequests.last())
    }

    @Test
    fun `management submits a saved language-only search`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val target = searchableComic(SiteId.NHENTAI)
        val recipe = harness.subscriptionRepository.saveSavedSearch(
            SavedSearch("language", "Japanese", siteIds = listOf(target.id), language = ComicLanguage.JAPANESE),
        )

        harness.searchViewModel(listOf(target), RavenRoute.Search(savedSearchId = recipe.id))
        advanceUntilIdle()

        assertEquals(listOf(ComicLanguage.JAPANESE), target.searchRequests.map { it.language })
    }
}
