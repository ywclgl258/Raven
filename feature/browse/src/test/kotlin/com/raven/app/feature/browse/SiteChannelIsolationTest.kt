package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.toSiteFeedRoute
import com.raven.app.core.sitespi.AccountFolder
import com.raven.app.core.sitespi.AccountFolderPage
import com.raven.app.core.sitespi.AccountFolders
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteCatalog
import com.raven.app.core.sitespi.SiteStatus
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SiteChannelIsolationTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun staleFolderSelectionsRequireReselectionWithoutFetchingOrLeakingPreviousItems() = runTest(mainDispatcherRule.dispatcher) {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val site = SiteId.ASMR100
        val sessions = InMemorySiteSessionStore()
        sessions.saveBearerToken(site, "fixture-1", "first")
        val requests = mutableListOf<String>()
        fun folders() = AccountFolders(
            site, sessions, "听单", MediaKind.AUDIO,
            index = { page, _ ->
                val rows = if (page == 1) listOf(AccountFolder("first", "A"), AccountFolder("bad", "B"))
                else (1..100).map { AccountFolder("new-$it", "New $it") }
                AccountFolderPage(rows, page, more = page == 1)
            },
            contents = { id, request, _ ->
                requests += id
                if (id == "bad") throw SiteException.ParseError("private data", site)
                FeedPage(
                    items = listOf(sampleMediaItem(site, "work", MediaKind.AUDIO)),
                    nextPage = request.page + 1,
                    hasMore = true,
                )
            },
        )
        val restoredChoice = folders().list(1).folders.first().id
        val active = folders()
        val source = FakeSitePlugin(
            descriptor = SiteDescriptor(site, "音声", primaryKind = MediaKind.AUDIO, defaultHost = "audio.invalid"),
            feedHandler = { error("Folders must not use the public feed") },
        )
        val plugin = object : SitePlugin by source {
            override val accountFolders = active
            override val authProvider = object : AuthProvider {
                override val mode = AuthMode.JwtBearer
                override suspend fun currentAuthState() = AuthState(sessions.hasSession(site), epoch = sessions.authEpoch(site))
            }
        }
        fun viewModel(choice: String) = SiteFeedViewModel(
            active.section.copy(category = choice).toSiteFeedRoute(site), SiteRegistry(listOf(plugin)),
            harness.preferencesRepository, harness.historyRepository, harness.shelfRepository,
            harness.subscriptionRepository, harness.dispatchers,
            dependencies = SiteFeedViewModelDependencies(sessionStore = sessions),
        )
        fun assertExpired(state: SiteFeedUiState) {
            assertTrue(state.folderSelectionExpired)
            assertTrue(state.items.isEmpty())
            assertFalse(state.isLoading || state.hasMore || state.authGateRequired)
            assertNull(state.errorMessage)
            assertNull(state.paginationErrorMessage)
        }
        viewModel(restoredChoice).uiState.test {
            advanceUntilIdle()
            assertExpired(expectMostRecentItem())
            assertTrue(requests.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
        val choices = active.list(1).folders
        viewModel(choices.last().id).uiState.test {
            advanceUntilIdle()
            val parseFailure = expectMostRecentItem()
            assertFalse(parseFailure.folderSelectionExpired)
            assertEquals("页面解析异常，站点结构可能已更新", parseFailure.errorMessage)
            cancelAndIgnoreRemainingEvents()
        }
        val vm = viewModel(choices.first().id)
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals("work", expectMostRecentItem().items.single().id)
            active.list(2)
            vm.loadNextPage()
            advanceUntilIdle()
            assertExpired(expectMostRecentItem())
            assertEquals(listOf("bad", "first"), requests)
            cancelAndIgnoreRemainingEvents()
        }
        viewModel(active.list(1).folders.first().id).uiState.test {
            advanceUntilIdle()
            assertEquals("work", expectMostRecentItem().items.single().id)
            sessions.saveBearerToken(site, "fixture-2", "second")
            advanceUntilIdle()
            assertExpired(expectMostRecentItem())
            assertEquals(listOf("bad", "first", "first"), requests)
            assertTrue(source.feedRequests.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun liveCatalogChangesRefreshHomeWithoutRecreatingViewModel() = runTest(mainDispatcherRule.dispatcher) {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val original = SiteId.HANIME1
        val extra = SiteId("newphoto")
        fun plugin(id: SiteId, item: String) = FakeSitePlugin(
            descriptor = SiteDescriptor(id, id.value, primaryKind = MediaKind.PHOTO, defaultHost = "photos.example"),
            homeHandler = {
                HomeFeed(siteId = id, primaryFeedPage = FeedPage(items = listOf(sampleMediaItem(id, item, MediaKind.PHOTO))))
            },
        )
        val base = plugin(original, "base")
        val registry = SiteRegistry(listOf(base))
        val vm = HomeViewModel(
            registry, harness.preferencesRepository, harness.historyRepository,
            harness.favoriteRepository, harness.shelfRepository, harness.browsePositionRepository, harness.dispatchers,
        )
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals("base", expectMostRecentItem().primaryItems.single().id)
            for (version in 1L..2L) {
                registry.install(SiteCatalog(listOf(base, plugin(extra, "item$version")),
                    mapOf(original to SiteStatus.DISABLED), mapOf(extra to version)))
                advanceUntilIdle()
                val updated = expectMostRecentItem()
                assertEquals(listOf(extra), updated.allSites.map { it.id })
                assertEquals("item$version", updated.primaryItems.single().id)
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `homepage paginates its primary feed independent of other shelves`() = runTest(mainDispatcherRule.dispatcher) {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val siteId = SiteId.MANGACOPY
        harness.preferencesRepository.sites.setActiveSiteId(siteId)
        val first = sampleMediaItem(siteId, "latest-1", MediaKind.SERIAL_COMIC)
        val finished = sampleMediaItem(siteId, "finished-1", MediaKind.SERIAL_COMIC)
        val primaryRequest = FeedRequest(siteId, section = "latest", sort = FeedSort.NEWEST)
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(siteId, "漫画", primaryKind = MediaKind.SERIAL_COMIC, defaultHost = "example.org"),
            homeHandler = {
                HomeFeed(
                    siteId = siteId,
                    sections = listOf(FeedSection("finish", "完结", items = listOf(finished), seeAllRequest = FeedRequest(siteId, section = "finish"))),
                    primaryFeedPage = FeedPage(items = listOf(first), nextPage = 2, nextCursor = "latest-cursor", hasMore = true),
                    primaryFeedRequest = primaryRequest,
                )
            },
            feedHandler = { request ->
                FeedPage(items = listOf(sampleMediaItem(siteId, "${request.section}-${request.page}", MediaKind.SERIAL_COMIC)))
            },
        )
        val vm = HomeViewModel(
            SiteRegistry(listOf(plugin)), harness.preferencesRepository, harness.historyRepository,
            harness.favoriteRepository, harness.shelfRepository, harness.browsePositionRepository, harness.dispatchers,
        )
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(listOf(finished), expectMostRecentItem().sections.single().items)
            vm.loadNextPage()
            advanceUntilIdle()
            assertEquals(listOf("latest-1", "latest-2"), expectMostRecentItem().primaryItems.map { it.id })
            assertEquals(primaryRequest.copy(page = 2, cursor = "latest-cursor"), plugin.feedRequests.single())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `protected channel reloads on login and discards a late page after account switch`() = runTest(mainDispatcherRule.dispatcher) {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val siteId = SiteId.IWARA
        val sessions = InMemorySiteSessionStore()
        val appendStarted = CompletableDeferred<Unit>()
        val releaseOldAppend = CompletableDeferred<Unit>()
        val source = FakeSitePlugin(
            descriptor = SiteDescriptor(
                siteId, "Iwara", primaryKind = MediaKind.VIDEO, defaultHost = "example.org",
                sections = listOf(SiteSectionSpec("following", "关注图库", mediaKind = MediaKind.PHOTO, requiresAuth = true)),
            ),
            feedHandler = { request ->
                val account = sessions.getUsername(siteId)
                if (request.page == 2 && account == "first") {
                    appendStarted.complete(Unit)
                    withContext(NonCancellable) { releaseOldAppend.await() }
                }
                FeedPage(
                    items = listOf(sampleMediaItem(siteId, "$account-${request.page}", MediaKind.PHOTO)),
                    nextPage = 2.takeIf { request.page == 1 },
                    hasMore = request.page == 1,
                )
            },
        )
        val plugin = object : SitePlugin by source {
            override val authProvider: AuthProvider = object : AuthProvider {
                override val mode = AuthMode.JwtBearer
                override suspend fun currentAuthState() = AuthState(sessions.getUsername(siteId) != null)
            }
        }
        val vm = SiteFeedViewModel(
            RavenRoute.SiteFeed(siteId.value, section = "following"), SiteRegistry(listOf(plugin)),
            harness.preferencesRepository, harness.historyRepository, harness.shelfRepository,
            harness.subscriptionRepository, harness.dispatchers,
            dependencies = SiteFeedViewModelDependencies(sessionStore = sessions),
        )
        vm.uiState.test {
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().authGateRequired)
            assertTrue(source.feedRequests.isEmpty())
            sessions.saveBearerToken(siteId, "test-first", "first")
            advanceUntilIdle()
            assertEquals("first-1", expectMostRecentItem().items.single().id)
            assertEquals(MediaKind.PHOTO, source.feedRequests.single().mediaKind)

            vm.loadNextPage()
            appendStarted.await()
            try {
                sessions.clearSite(siteId)
                advanceUntilIdle()
                val loggedOut = expectMostRecentItem()
                assertTrue(loggedOut.authGateRequired)
                assertTrue(loggedOut.items.isEmpty())
                sessions.saveBearerToken(siteId, "test-second", "second")
                advanceUntilIdle()
                assertEquals("second-1", expectMostRecentItem().items.single().id)
            } finally {
                releaseOldAppend.complete(Unit)
            }
            advanceUntilIdle()
            assertEquals("second-1", vm.uiState.value.items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
