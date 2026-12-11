package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchResultIsolationTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `single-site logout hides retained results and drops a pending append`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val sessions = InMemorySiteSessionStore()
        val siteId = SiteId.EXHENTAI
        val releaseAppend = CompletableDeferred<Unit>()
        var account = "first"
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(siteId, "ExHentai", primaryKind = MediaKind.COMIC, defaultHost = "ex.example"),
            requiresAuthGateFlag = true,
            isAuthenticated = true,
            searchHandler = { request ->
                val result = resultPage(siteId, account, request.page)
                if (request.page > 1) releaseAppend.await()
                result
            },
        )
        sessions.saveCookies(SiteId.EHENTAI, mapOf("test-session" to account))
        val vm = harness.viewModel(sessions, plugin)

        vm.uiState.test {
            vm.updateQuery("query")
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals(listOf("first-1"), expectMostRecentItem().singleSiteItems.map { it.id })
            vm.loadNextSingleSitePage()
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().singleSiteLoadingMore)

            plugin.isAuthenticated = false
            sessions.clearSite(SiteId.EHENTAI)
            advanceUntilIdle()
            val loggedOut = expectMostRecentItem()
            assertFalse(loggedOut.singleSiteHasMore)
            assertFalse(loggedOut.singleSiteLoadingMore)
            assertTrue(loggedOut.singleSiteItems.isEmpty())
            releaseAppend.complete(Unit)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.singleSiteItems.isEmpty())

            account = "replacement"
            plugin.isAuthenticated = true
            sessions.saveCookies(SiteId.EHENTAI, mapOf("test-session" to account))
            vm.loadNextSingleSitePage()
            advanceUntilIdle()
            assertEquals(listOf(1, 2), plugin.searchRequests.map { it.page })
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals(listOf("replacement-1"), expectMostRecentItem().singleSiteItems.map { it.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `cross-site logout invalidates only the affected bucket and retry cannot republish a late page`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val sessions = InMemorySiteSessionStore()
        val protectedSite = SiteId.EXHENTAI
        val publicSite = SiteId.NHENTAI
        val releaseAppend = CompletableDeferred<Unit>()
        val releaseRetry = CompletableDeferred<Unit>()
        var account = "first"
        val protected = FakeSitePlugin(
            descriptor = SiteDescriptor(protectedSite, "ExHentai", primaryKind = MediaKind.COMIC, defaultHost = "ex.example"),
            requiresAuthGateFlag = true,
            isAuthenticated = true,
            searchHandler = { request ->
                val requestedAccount = account
                if (request.page > 1) withContext(NonCancellable) { releaseAppend.await() }
                if (requestedAccount == "replacement") releaseRetry.await()
                resultPage(protectedSite, requestedAccount, request.page)
            },
        )
        val anonymous = FakeSitePlugin(
            descriptor = SiteDescriptor(publicSite, "nHentai", primaryKind = MediaKind.COMIC, defaultHost = "nh.example"),
            searchHandler = { FeedPage(listOf(sampleMediaItem(publicSite, "public", MediaKind.COMIC))) },
        )
        sessions.saveCookies(SiteId.EHENTAI, mapOf("test-session" to account))
        harness.preferencesRepository.sites.setActiveSiteId(publicSite)
        val vm = harness.viewModel(sessions, protected, anonymous, route = RavenRoute.Search(crossSite = true))

        vm.uiState.test {
            vm.updateQuery("query")
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals(setOf("first-1", "public"), expectMostRecentItem().crossSiteMediaItems.map { it.id }.toSet())
            try {
                vm.loadMoreCrossSite(protectedSite)
                advanceUntilIdle()
                assertTrue(expectMostRecentItem().crossSiteBuckets.first { it.site.id == protectedSite }.isLoadingMore)

                protected.isAuthenticated = false
                sessions.clearSite(SiteId.EHENTAI)
                advanceUntilIdle()
                val loggedOut = expectMostRecentItem()
                assertEquals(listOf("public"), loggedOut.crossSiteMediaItems.map { it.id })
                assertFalse(loggedOut.crossSiteBuckets.first { it.site.id == protectedSite }.hasMore)

                account = "replacement"
                protected.isAuthenticated = true
                sessions.saveCookies(SiteId.EHENTAI, mapOf("test-session" to account))
                vm.loadMoreCrossSite(protectedSite)
                vm.retryCrossSite(protectedSite)
                advanceUntilIdle()
                val retrying = expectMostRecentItem()
                assertEquals(listOf("public"), retrying.crossSiteMediaItems.map { it.id })
                assertEquals(CrossSiteStatus.LOADING, retrying.crossSiteBuckets.first { it.site.id == protectedSite }.status)
                assertEquals(listOf(1, 2, 1), protected.searchRequests.map { it.page })

                account = "current"
                sessions.saveCookies(SiteId.EHENTAI, mapOf("test-session" to account))
                advanceUntilIdle()
                assertEquals(listOf("public"), expectMostRecentItem().crossSiteMediaItems.map { it.id })
            } finally {
                releaseAppend.complete(Unit)
                releaseRetry.complete(Unit)
            }
            advanceUntilIdle()
            assertEquals(listOf("public"), vm.uiState.value.crossSiteMediaItems.map { it.id })
            vm.retryCrossSite(protectedSite)
            advanceUntilIdle()
            assertEquals(setOf("current-1", "public"), expectMostRecentItem().crossSiteMediaItems.map { it.id }.toSet())
            assertEquals(1, anonymous.searchRequests.size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun resultPage(siteId: SiteId, account: String, page: Int) = FeedPage(
        items = listOf(sampleMediaItem(siteId, "$account-$page", MediaKind.COMIC)),
        nextPage = (page + 1).takeIf { page == 1 },
        hasMore = page == 1,
    )

    private fun BrowseTestHarness.viewModel(
        sessions: InMemorySiteSessionStore,
        vararg plugins: FakeSitePlugin,
        route: RavenRoute.Search = RavenRoute.Search(),
    ) = SearchViewModel(
        initialRoute = route,
        dependencies = SearchViewModelDependencies(
            siteRegistry = SiteRegistry(plugins.asList()),
            preferencesRepository = preferencesRepository,
            searchHistoryRepository = searchHistoryRepository,
            subscriptionRepository = subscriptionRepository,
            historyRepository = historyRepository,
            shelfRepository = shelfRepository,
            dispatchers = dispatchers,
            sessionStore = sessions,
        ),
    )
}
