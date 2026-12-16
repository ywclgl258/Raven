package com.raven.app.feature.browse

import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CrossSiteLanguageTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `cross-site search keeps submitted language snapshot across pagination, retry, and supplement`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val sessions = InMemorySiteSessionStore()
        var failSiteA = false
        val siteA = FakeSitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.NHENTAI,
                displayName = "nHentai",
                shortName = "nHentai",
                primaryKind = MediaKind.COMIC,
                defaultHost = "nhentai.net",
                capabilities = setOf(SiteCapability.SEARCH, SiteCapability.LANGUAGE_FILTER),
            ),
            searchHandler = { req ->
                if (failSiteA) throw SiteException.Network("temporary failure")
                FeedPage(
                    items = listOf(
                        sampleMediaItem(SiteId.NHENTAI, "a_p${req.page}", MediaKind.COMIC, title = "A p${req.page}"),
                    ),
                    nextPage = req.page + 1,
                    hasMore = true,
                )
            },
        )
        val siteB = FakeSitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.HITOMI,
                displayName = "Hitomi",
                shortName = "Hitomi",
                primaryKind = MediaKind.COMIC,
                defaultHost = "hitomi.la",
                capabilities = setOf(SiteCapability.SEARCH, SiteCapability.LANGUAGE_FILTER),
            ),
            searchHandler = { req ->
                FeedPage(
                    items = listOf(sampleMediaItem(SiteId.HITOMI, "b_p${req.page}", MediaKind.COMIC, title = "B")),
                    hasMore = false,
                )
            },
        )
        val siteC = FakeSitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.R34V,
                displayName = "Rule34Video",
                shortName = "R34V",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "rule34video.com",
                capabilities = setOf(SiteCapability.SEARCH),
            ),
            searchHandler = { req ->
                FeedPage(
                    items = listOf(sampleMediaItem(SiteId.R34V, "c_p${req.page}", MediaKind.VIDEO, title = "C")),
                    hasMore = false,
                )
            },
        )
        val siteD = FakeSitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.WNACG,
                displayName = "WNACG",
                shortName = "WNACG",
                primaryKind = MediaKind.COMIC,
                defaultHost = "wnacg.com",
                capabilities = setOf(SiteCapability.SEARCH, SiteCapability.LANGUAGE_FILTER),
            ),
            searchHandler = { req ->
                FeedPage(
                    items = listOf(sampleMediaItem(SiteId.WNACG, "d_p${req.page}", MediaKind.COMIC, title = "D")),
                    hasMore = false,
                )
            },
        )

        harness.settingsDataStore.sites.setSiteLanguage(SiteId.NHENTAI, ComicLanguage.CHINESE)
        harness.settingsDataStore.sites.setSiteLanguage(SiteId.WNACG, ComicLanguage.CHINESE)
        harness.settingsDataStore.sites.setSiteLanguage(SiteId.R34V, ComicLanguage.CHINESE)
        harness.settingsDataStore.sites.setCrossSearchSiteIds(listOf(SiteId.NHENTAI, SiteId.HITOMI, SiteId.R34V))

        val vm = SearchViewModel(
            initialRoute = RavenRoute.Search(crossSite = true),
            dependencies = SearchViewModelDependencies(
                siteRegistry = SiteRegistry(listOf(siteA, siteB, siteC, siteD)),
                preferencesRepository = harness.preferencesRepository,
                searchHistoryRepository = harness.searchHistoryRepository,
                subscriptionRepository = harness.subscriptionRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
                sessionStore = sessions,
            ),
        )
        vm.session.input.update {
            it.copy(advancedFilters = AdvancedSearchFilters(siteLanguages = mapOf(SiteId.HITOMI to ComicLanguage.CHINESE_AND_JAPANESE)))
        }
        vm.updateQuery("cosplay")
        vm.submitSearch()
        advanceUntilIdle()

        assertEquals(listOf(ComicLanguage.CHINESE), siteA.searchRequests.map { it.language })
        assertEquals(listOf(ComicLanguage.CHINESE_AND_JAPANESE), siteB.searchRequests.map { it.language })
        assertEquals(listOf(ComicLanguage.ALL), siteC.searchRequests.map { it.language })
        assertTrue(siteD.searchRequests.isEmpty())

        // Mutate default site languages after initial batch
        harness.settingsDataStore.sites.setSiteLanguage(SiteId.NHENTAI, ComicLanguage.JAPANESE)
        harness.settingsDataStore.sites.setSiteLanguage(SiteId.WNACG, ComicLanguage.JAPANESE)
        advanceUntilIdle()

        // Load more, retry, and supplement site D must all stay on submitted CHINESE snapshot
        vm.loadMoreCrossSite(SiteId.NHENTAI)
        advanceUntilIdle()
        failSiteA = true
        vm.retryCrossSite(SiteId.NHENTAI)
        advanceUntilIdle()
        failSiteA = false
        vm.retryCrossSite(SiteId.NHENTAI)
        advanceUntilIdle()

        val initialACount = siteA.searchRequests.size
        val initialBCount = siteB.searchRequests.size
        vm.applyCrossSearchSites(listOf(SiteId.NHENTAI, SiteId.HITOMI, SiteId.R34V, SiteId.WNACG))
        advanceUntilIdle()

        assertEquals(initialACount, siteA.searchRequests.size)
        assertEquals(initialBCount, siteB.searchRequests.size)
        assertEquals(listOf(ComicLanguage.CHINESE), siteD.searchRequests.map { it.language })
        assertEquals(listOf(ComicLanguage.CHINESE, ComicLanguage.CHINESE, ComicLanguage.CHINESE, ComicLanguage.CHINESE), siteA.searchRequests.map { it.language })
        assertEquals(listOf(ComicLanguage.CHINESE_AND_JAPANESE), siteB.searchRequests.map { it.language })
        assertEquals(listOf(ComicLanguage.ALL), siteC.searchRequests.map { it.language })

        // New submit adopts updated default JAPANESE
        vm.submitSearch()
        advanceUntilIdle()
        assertEquals(ComicLanguage.JAPANESE, siteA.searchRequests.last().language)
        assertEquals(ComicLanguage.CHINESE_AND_JAPANESE, siteB.searchRequests.last().language)
        assertEquals(ComicLanguage.ALL, siteC.searchRequests.last().language)
        assertEquals(ComicLanguage.JAPANESE, siteD.searchRequests.last().language)
    }

    @Test
    fun `switching account while queued discards late cross-site result and requests omit preferences repo`() = runTest {
        val hasPrefsField = CrossSiteSearchRequests::class.java.declaredFields.any {
            PreferencesRepository::class.java.isAssignableFrom(it.type)
        }
        assertFalse("CrossSiteSearchRequests must not hold PreferencesRepository", hasPrefsField)

        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val sessions = InMemorySiteSessionStore()
        sessions.saveCookies(SiteId.NHENTAI, mapOf("s" to "first"))
        val gate = CompletableDeferred<Unit>()
        val siteA = FakeSitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.NHENTAI,
                displayName = "nHentai",
                shortName = "nHentai",
                primaryKind = MediaKind.COMIC,
                defaultHost = "nhentai.net",
                capabilities = setOf(SiteCapability.SEARCH, SiteCapability.LANGUAGE_FILTER),
            ),
            searchHandler = {
                gate.await()
                FeedPage(listOf(sampleMediaItem(SiteId.NHENTAI, "stale-1", MediaKind.COMIC, title = "Stale")))
            },
        )
        harness.settingsDataStore.sites.setCrossSearchSiteIds(listOf(SiteId.NHENTAI))
        val vm = SearchViewModel(
            initialRoute = RavenRoute.Search(initialQuery = "tag", crossSite = true),
            dependencies = SearchViewModelDependencies(
                siteRegistry = SiteRegistry(listOf(siteA)),
                preferencesRepository = harness.preferencesRepository,
                searchHistoryRepository = harness.searchHistoryRepository,
                subscriptionRepository = harness.subscriptionRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
                sessionStore = sessions,
            ),
        )
        runCurrent()
        // Switch account before queued/in-flight search completes
        sessions.saveCookies(SiteId.NHENTAI, mapOf("s" to "second"))
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.crossSiteMediaItems.isEmpty())
    }
}
