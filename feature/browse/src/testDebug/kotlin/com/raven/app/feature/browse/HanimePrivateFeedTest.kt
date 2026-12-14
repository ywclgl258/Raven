package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.video.HanimeSitePlugin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HanimePrivateFeedTest {
    @get:Rule val main = MainDispatcherRule()
    private val sessions = InMemorySiteSessionStore()
    private val requests = mutableListOf<SiteHttpRequest>()
    private var expireAppend = true
    private var beforeUnauthorized: suspend () -> Unit = {}
    private val plugin = HanimeSitePlugin(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            val secondPage = "page=2" in request.url.substringAfter('?').split('&')
            if (secondPage && expireAppend) {
                beforeUnauthorized()
                return SiteHttpResponse(401, request.url)
            }
            val id = when {
                secondPage -> "333"
                "/user/222/" in request.url -> "222"
                else -> "111"
            }
            val html = """
                <h1>list-$id</h1>
                <div class="video-item-container" title="card-$id">
                    <a class="video-link" href="/watch?v=$id">watch</a>
                    <img class="main-thumb" src="https://cdn.example.test/cover.jpg">
                </div>
                <ul class="pagination"><li><a href="?page=2">2</a></li></ul>
            """.trimIndent()
            return SiteHttpResponse(200, request.url, body = html.toByteArray())
        }
    }, sessions)

    private fun feed(section: String = "my_saves", source: SitePlugin = plugin): SiteFeedViewModel {
        val harness = BrowseTestHarness(main.dispatcher)
        return SiteFeedViewModel(
            RavenRoute.SiteFeed(plugin.id.value, section = section), SiteRegistry(listOf(source)),
            harness.preferencesRepository, harness.historyRepository, harness.shelfRepository,
            harness.subscriptionRepository, harness.dispatchers,
            SiteFeedViewModelDependencies(sessionStore = sessions),
        )
    }

    private fun explore(source: SitePlugin = plugin): ExploreViewModel {
        val harness = BrowseTestHarness(main.dispatcher)
        return ExploreViewModel(
            SiteRegistry(listOf(source)), harness.preferencesRepository, harness.historyRepository,
            harness.shelfRepository, harness.dispatchers, ExploreViewModelDependencies(sessionStore = sessions),
        )
    }

    private suspend fun signIn(id: String) {
        plugin.authProvider.importCookiesFromVerifiedPage(
            mapOf("hanime1_session" to "fixture-$id"), plugin.descriptor.baseUrl, """<a href="/user/$id">me</a>""",
        )
    }

    @Test
    fun expiredAppendDropsPrivateItemsTitleAndCursorWithoutEpochChange() = runTest(main.dispatcher) {
        sessions.saveChallengeSession(plugin.id, ChallengeSession("fixture", "agent", issuingOrigin = plugin.descriptor.baseUrl))
        val vm = feed()
        vm.uiState.test {
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().authGateRequired)
            assertTrue(requests.isEmpty())
            signIn("111")
            advanceUntilIdle()
            val epoch = sessions.authEpoch(plugin.id)
            val loaded = expectMostRecentItem()
            assertEquals("111", loaded.items.single().id)
            assertEquals("list-111", loaded.title)
            assertEquals(sessions.browseEpoch(plugin), loaded.privateFeedEpoch)
            assertTrue(loaded.hasMore)
            vm.loadNextPage()
            advanceUntilIdle()
            val expired = expectMostRecentItem()
            assertEquals(epoch, sessions.authEpoch(plugin.id))
            assertTrue(expired.authGateRequired)
            assertTrue(expired.items.isEmpty())
            assertFalse(expired.title.contains("111"))
            assertTrue(expired.errorMessage.orEmpty().contains("重新登录"))
            assertFalse(expired.hasMore || expired.isLoadingMore)
            assertNull(expired.paginationErrorMessage)
            assertNull(expired.privateFeedEpoch)
            assertEquals(listOf(epoch, epoch), requests.map { it.authEpoch })
            assertTrue(requests.none { it.allowCache })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun stoppedPrivateFeedNeverReplaysPriorAccount() = runTest(main.dispatcher) {
        signIn("111")
        val vm = feed()
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals("111", expectMostRecentItem().items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        assertTrue(vm.uiState.value.items.isEmpty())
        plugin.authProvider.logout()
        signIn("222")
        advanceUntilIdle()
        assertEquals(1, requests.size)
        vm.uiState.test {
            assertTrue(awaitItem().items.isEmpty())
            advanceUntilIdle()
            assertEquals("222", expectMostRecentItem().items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun lateUnauthorizedPageCannotLockNewAccount() = runTest(main.dispatcher) {
        val release = CompletableDeferred<Unit>()
        beforeUnauthorized = { withContext(NonCancellable) { release.await() } }
        signIn("111")
        val vm = feed()
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals("111", expectMostRecentItem().items.single().id)
            vm.loadNextPage()
            runCurrent()
            try {
                assertTrue(requests.last().url.endsWith("/user/111/saves?page=2"))
                plugin.authProvider.logout()
                signIn("222")
                advanceUntilIdle()
                assertEquals("222", expectMostRecentItem().items.single().id)
            } finally {
                release.complete(Unit)
            }
            advanceUntilIdle()
            assertEquals("222", vm.uiState.value.items.single().id)
            assertFalse(vm.uiState.value.authGateRequired)
            assertNull(vm.uiState.value.paginationErrorMessage)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun expireCookieWithoutChangingEpoch() {
        val epoch = sessions.authEpoch(plugin.id)
        assertTrue(sessions.storeSessionSnapshotIfEpoch(plugin.id, epoch, emptyMap(), emptyMap(), bumpEpoch = false))
        assertEquals(epoch, sessions.authEpoch(plugin.id))
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)
    }

    @Test
    fun stoppedFeedNeverEmitsCachedPageAfterCookieDeletion() = runTest(main.dispatcher) {
        signIn("111")
        val vm = feed()
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals("111", expectMostRecentItem().items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        expireCookieWithoutChangingEpoch()
        val states = mutableListOf<SiteFeedUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { states += it } }
        advanceUntilIdle()
        states.forEach {
            assertTrue(it.items.isEmpty())
            assertFalse(it.title.contains("111") || it.hasMore || it.isLoadingMore)
            assertNull(it.privateFeedEpoch)
            assertNull(it.paginationErrorMessage)
        }
        assertTrue(states.last().authGateRequired)
        assertEquals(1, requests.size)
    }

    @Test
    fun stoppedExploreNeverEmitsCachedPageAfterCookieDeletion() = runTest(main.dispatcher) {
        signIn("111")
        val vm = explore()
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectSection(expectMostRecentItem().availableSections.single { it.id == "my_saves" })
            advanceUntilIdle()
            assertEquals("111", expectMostRecentItem().items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        expireCookieWithoutChangingEpoch()
        val states = mutableListOf<ExploreUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { states += it } }
        advanceUntilIdle()
        states.forEach {
            assertTrue(it.items.isEmpty())
            assertNull(it.pageTitle)
            assertFalse(it.hasMore || it.isLoadingMore)
            assertNull(it.privateFeedEpoch)
            assertNull(it.paginationErrorMessage)
        }
        assertTrue(states.last().authGateRequired)
        assertEquals(1, requests.size)
    }

    private fun pauseRecheck(pause: suspend () -> Unit) = object : SitePlugin by plugin {
        override val authProvider = object : AuthProvider by plugin.authProvider {
            private var checks = 0
            override suspend fun currentAuthState(): AuthState {
                val result = plugin.authProvider.currentAuthState()
                if (++checks == 2) pause()
                return result
            }
        }
    }

    @Test
    fun lateSuccessfulRecheckCannotRestorePreviousAccount() = runTest(main.dispatcher) {
        signIn("111")
        val release = CompletableDeferred<Unit>()
        val vm = feed(source = pauseRecheck { withContext(NonCancellable) { release.await() } })
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals("111", expectMostRecentItem().items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        val states = mutableListOf<SiteFeedUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { states += it } }
        runCurrent()
        try {
            assertTrue(states.all { it.items.isEmpty() && it.privateFeedEpoch == null })
            plugin.authProvider.logout()
            signIn("222")
            advanceUntilIdle()
            assertEquals("222", states.last().items.single().id)
        } finally {
            release.complete(Unit)
        }
        advanceUntilIdle()
        assertTrue(states.none { state -> state.title.contains("111") || state.items.any { it.id == "111" } })
        assertEquals("222", states.last().items.single().id)
        assertEquals(2, requests.size)
    }

    @Test
    fun exploreOnlyResumesSecondPageAfterSuccessfulRecheck() = runTest(main.dispatcher) {
        expireAppend = false
        signIn("111")
        val release = CompletableDeferred<Unit>()
        val vm = explore(pauseRecheck { release.await() })
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectSection(expectMostRecentItem().availableSections.single { it.id == "my_saves" })
            advanceUntilIdle()
            vm.loadNextPage()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().currentPage)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        val states = mutableListOf<ExploreUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect { states += it } }
        runCurrent()
        try {
            assertTrue(states.last().isLoading)
            assertTrue(states.all { it.items.isEmpty() && it.pageTitle == null && it.privateFeedEpoch == null && !it.hasMore })
        } finally {
            release.complete(Unit)
        }
        advanceUntilIdle()
        assertEquals(2, states.last().currentPage)
        assertEquals(listOf("111", "333"), states.last().items.map { it.id })
        assertEquals(2, requests.size)
    }

    @Test
    fun sameSessionResumesPrivatePagesWithoutRefetching() = runTest(main.dispatcher) {
        expireAppend = false
        signIn("111")
        val vm = feed()
        vm.uiState.test {
            advanceUntilIdle()
            vm.loadNextPage()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().currentPage)
            cancelAndIgnoreRemainingEvents()
        }
        advanceUntilIdle()
        assertTrue(vm.uiState.value.items.isEmpty())
        vm.uiState.test {
            advanceUntilIdle()
            val restored = expectMostRecentItem()
            assertEquals(2, restored.currentPage)
            assertEquals(listOf("111", "333"), restored.items.map { it.id })
            assertEquals(2, requests.size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun explorePrivateSectionDropsExpiredPageAndTitle() = runTest(main.dispatcher) {
        val vm = explore()
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectSection(expectMostRecentItem().availableSections.single { it.id == "my_saves" })
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().authGateRequired)
            assertTrue(requests.isEmpty())
            signIn("111")
            advanceUntilIdle()
            val first = expectMostRecentItem()
            assertEquals("111", first.items.single().id)
            assertEquals("list-111", first.pageTitle)
            assertEquals(sessions.browseEpoch(plugin), first.privateFeedEpoch)
            val epoch = sessions.authEpoch(plugin.id)
            vm.loadNextPage()
            advanceUntilIdle()
            val expired = expectMostRecentItem()
            assertEquals(epoch, sessions.authEpoch(plugin.id))
            assertTrue(expired.authGateRequired)
            assertTrue(expired.items.isEmpty())
            assertNull(expired.pageTitle)
            assertNull(expired.privateFeedEpoch)
            assertNull(expired.paginationErrorMessage)
            assertFalse(expired.hasMore || expired.isLoadingMore)
            assertTrue(expired.errorMessage.orEmpty().contains("重新登录"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun stoppedExploreCannotReplayPrivateResultsAfterSwitch() = runTest(main.dispatcher) {
        signIn("111")
        val vm = explore()
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectSection(expectMostRecentItem().availableSections.single { it.id == "my_saves" })
            advanceUntilIdle()
            assertEquals("111", expectMostRecentItem().items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        plugin.authProvider.logout()
        signIn("222")
        advanceUntilIdle()
        assertEquals(1, requests.size)
        vm.uiState.test {
            val replay = awaitItem()
            assertTrue(replay.items.isEmpty())
            assertNull(replay.pageTitle)
            advanceUntilIdle()
            assertEquals("222", expectMostRecentItem().items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun publicExploreKeepsReplayAndRetryablePagination() = runTest(main.dispatcher) {
        val vm = explore()
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectSection(expectMostRecentItem().availableSections.single { it.id == "recent" })
            advanceUntilIdle()
            vm.loadNextPage()
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertNull(state.privateFeedEpoch)
            assertFalse(state.authGateRequired)
            assertTrue(state.hasMore && state.paginationErrorMessage != null)
            cancelAndIgnoreRemainingEvents()
        }
        advanceUntilIdle()
        assertEquals("111", vm.uiState.value.items.single().id)
    }

    @Test
    fun publicFeedRetainsReplayAndCachePolicy() = runTest(main.dispatcher) {
        val vm = feed("recent")
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals("111", expectMostRecentItem().items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
        advanceUntilIdle()
        assertEquals("111", vm.uiState.value.items.single().id)
        assertNull(vm.uiState.value.privateFeedEpoch)
        assertTrue(requests.single().allowCache)
        assertNull(requests.single().authEpoch)
    }
}
