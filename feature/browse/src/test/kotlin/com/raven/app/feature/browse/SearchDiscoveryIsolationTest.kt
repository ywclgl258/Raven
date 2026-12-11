package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchDiscoveryIsolationTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `protected hot works disappear on logout and late loads cannot cross site or account boundaries`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val sessions = InMemorySiteSessionStore()
        val gatedSite = SiteId.EXHENTAI
        val publicSite = SiteId.NHENTAI
        var accountWork = "first-account-work"
        var accountLoad: CompletableDeferred<Unit>? = null
        val gated = FakeSitePlugin(
            descriptor = SiteDescriptor(
                gatedSite, "ExHentai", primaryKind = MediaKind.COMIC, defaultHost = "ex.example",
                networkProfile = SiteNetworkProfile(requiresAuthGate = true),
            ),
            isAuthenticated = true,
            homeHandler = {
                val requestedWork = accountWork
                accountLoad?.let { release -> withContext(NonCancellable) { release.await() } }
                homeWithWork(gatedSite, requestedWork)
            },
        )
        val releasePublicLoad = CompletableDeferred<Unit>()
        val publicPlugin = FakeSitePlugin(
            descriptor = SiteDescriptor(publicSite, "nHentai", primaryKind = MediaKind.COMIC, defaultHost = "nh.example"),
            homeHandler = {
                releasePublicLoad.await()
                homeWithWork(publicSite, "public-work")
            },
        )
        sessions.saveCookies(SiteId.EHENTAI, mapOf("test-session" to "first"))
        harness.preferencesRepository.sites.setActiveSiteId(gatedSite)
        val vm = harness.viewModel(sessions, gated, publicPlugin)
        val states = mutableListOf<SearchUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { states += it } }
        advanceUntilIdle()
        assertEquals(listOf("first-account-work"), states.last().hotWorksRanking.map { it.id })
        val beforeLogout = states.size

        gated.isAuthenticated = false
        sessions.clearSite(SiteId.EHENTAI)
        advanceUntilIdle()
        assertTrue(states.last().hotWorksRanking.isEmpty())
        assertEquals(1, gated.homeRequests.size)

        val releaseAccountLoad = CompletableDeferred<Unit>()
        try {
            accountLoad = releaseAccountLoad
            accountWork = "second-account-work"
            gated.isAuthenticated = true
            sessions.saveCookies(SiteId.EHENTAI, mapOf("test-session" to "second"))
            advanceUntilIdle()
            assertTrue(states.last().isLoadingDiscovery)
            assertTrue(states.last().hotWorksRanking.isEmpty())
            assertEquals(2, gated.homeRequests.size)

            vm.selectActiveSite(publicSite)
            advanceUntilIdle()
            assertEquals(publicSite, states.last().activeSite?.id)
            assertTrue(states.last().isLoadingDiscovery)
            assertTrue(states.last().hotWorksRanking.isEmpty())

            accountLoad = null
            accountWork = "third-account-work"
            sessions.saveCookies(SiteId.EHENTAI, mapOf("test-session" to "third"))
        } finally {
            releaseAccountLoad.complete(Unit)
            releasePublicLoad.complete(Unit)
        }
        advanceUntilIdle()
        assertEquals(listOf("public-work"), states.last().hotWorksRanking.map { it.id })

        sessions.saveCookies(publicSite, mapOf("visitor" to "changed"))
        advanceUntilIdle()
        assertEquals(1, publicPlugin.homeRequests.size)
        assertEquals(listOf("public-work"), states.last().hotWorksRanking.map { it.id })

        vm.selectActiveSite(gatedSite)
        advanceUntilIdle()
        assertEquals(listOf("third-account-work"), states.last().hotWorksRanking.map { it.id })
        assertTrue(states.all { state -> state.hotWorksRanking.all { it.siteId == state.activeSite?.id } })
        assertTrue(states.drop(beforeLogout).all { state ->
            state.hotWorksRanking.none { it.id == "first-account-work" || it.id == "second-account-work" }
        })
    }

    @Test
    fun `optional account cookies refresh discovery on login and logout`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val sessions = InMemorySiteSessionStore()
        val siteId = SiteId.EHENTAI
        val releaseAnonymousReload = CompletableDeferred<Unit>()
        var waitForAnonymousReload = false
        val feedPlugin = FakeSitePlugin(
            descriptor = SiteDescriptor(
                siteId, "E-Hentai", primaryKind = MediaKind.COMIC, defaultHost = "eh.example",
                capabilities = setOf(SiteCapability.AUTH),
            ),
            homeHandler = {
                val signedIn = sessions.hasSession(siteId)
                if (!signedIn && waitForAnonymousReload) releaseAnonymousReload.await()
                homeWithWork(siteId, if (signedIn) "signed-in-work" else "public-work")
            },
        )
        val plugin = object : SitePlugin by feedPlugin {
            override val authProvider = object : AuthProvider {
                override val mode = AuthMode.CookieImport(requiredCookies = setOf("test-session"))
            }
        }
        val vm = harness.viewModel(sessions, plugin)

        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(listOf("public-work"), expectMostRecentItem().hotWorksRanking.map { it.id })
            sessions.saveCookies(siteId, mapOf("test-session" to "signed-in"))
            advanceUntilIdle()
            assertEquals(listOf("signed-in-work"), expectMostRecentItem().hotWorksRanking.map { it.id })

            waitForAnonymousReload = true
            sessions.clearSite(siteId)
            advanceUntilIdle()
            val reloading = expectMostRecentItem()
            assertTrue(reloading.isLoadingDiscovery)
            assertTrue(reloading.hotWorksRanking.isEmpty())
            releaseAnonymousReload.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf("public-work"), expectMostRecentItem().hotWorksRanking.map { it.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun BrowseTestHarness.viewModel(sessions: InMemorySiteSessionStore, vararg plugins: SitePlugin) =
        SearchViewModel(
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

    private fun homeWithWork(siteId: SiteId, workId: String) = HomeFeed(
        siteId = siteId,
        primaryFeedPage = FeedPage(listOf(sampleMediaItem(siteId, workId, MediaKind.COMIC))),
    )
}
