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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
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
    private var firstId = "111"
    private var accountHeader = ""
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
            val id = if (secondPage) "333" else firstId
            val html = """
                <header>$accountHeader</header>
                <a href="/user/111">author</a>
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
        firstId = id
        accountHeader = """<a id="user-modal-trigger" href="/user/$id">me</a>"""
        plugin.authProvider.importCookiesFromVerifiedPage(
            mapOf("hanime1_session" to "fixture-$id"), plugin.descriptor.baseUrl, accountHeader,
        )
    }

    @Test
    fun expiredIdentityCannotOpenPrivateListsEvenWhenCredentialsRemain() = runTest(main.dispatcher) {
        signIn("111")
        val expired = object : SitePlugin by plugin {
            override val authProvider = object : AuthProvider by plugin.authProvider {
                override suspend fun currentAuthState() = AuthState(isAuthenticated = true, sessionExpired = true)
            }
        }
        assertFalse(expired.authProvider.channelAuthState().isAuthenticated)
        feed(source = expired).uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertTrue(state.authGateRequired)
            assertEquals(EXPIRED_SESSION_MESSAGE, state.errorMessage)
            assertTrue(requests.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun expiredFirstPageRequestsAnotherLoginInsteadOfShowingTheGuestGate() = runTest(main.dispatcher) {
        val vm = feed()
        vm.uiState.test {
            advanceUntilIdle()
            val guest = expectMostRecentItem()
            assertTrue(guest.authGateRequired)
            assertNull(guest.errorMessage)
            assertTrue(requests.isEmpty())
            signIn("111")
            accountHeader = "<a href='/login'>login</a>"
            advanceUntilIdle()
            val expired = expectMostRecentItem()
            assertTrue(expired.authGateRequired && expired.items.isEmpty())
            assertTrue(expired.errorMessage.orEmpty().contains("重新登录"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun expiredAppendRevokesSessionAndDropsPrivateItemsTitleAndCursor() = runTest(main.dispatcher) {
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
            assertEquals(epoch + 1, sessions.authEpoch(plugin.id))
            assertTrue(sessions.sessionExpired(plugin.id))
            assertFalse(sessions.hasSession(plugin.id))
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

    private fun <T> TestScope.record(flow: StateFlow<T>): List<T> {
        val states = mutableListOf<T>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect { states += it } }
        return states
    }

    private suspend fun expireCookieWithoutChangingEpoch() {
        val epoch = sessions.authEpoch(plugin.id)
        assertTrue(sessions.storeSessionSnapshotIfEpoch(plugin.id, epoch, emptyMap(), emptyMap(), bumpEpoch = false))
        assertEquals(epoch, sessions.authEpoch(plugin.id))
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)
    }

    private suspend fun TestScope.stopLoadedFeed(vm: SiteFeedViewModel) {
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals("111", expectMostRecentItem().items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        assertTrue(vm.uiState.value.items.isEmpty())
    }

    @Test
    fun stoppedFeedNeverEmitsCachedPageAfterCookieDeletion() = runTest(main.dispatcher) {
        signIn("111")
        val vm = feed()
        stopLoadedFeed(vm)
        expireCookieWithoutChangingEpoch()
        val states = record(vm.uiState)
        advanceUntilIdle()
        assertLockedFeed(states)
    }

    @Test
    fun cookieDeletedAfterSuccessfulRecheckPreventsReplayAndDispatch() = runTest(main.dispatcher) {
        signIn("111")
        val paused = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val vm = feed(source = pauseRecheck {
            paused.complete(Unit)
            release.await()
        })
        stopLoadedFeed(vm)
        val states = record(vm.uiState)
        runCurrent()
        try {
            assertTrue(paused.isCompleted)
            expireCookieWithoutChangingEpoch()
        } finally {
            release.complete(Unit)
        }
        advanceUntilIdle()
        assertLockedFeed(states)
    }

    private fun assertLockedFeed(states: List<SiteFeedUiState>) {
        states.forEach {
            assertTrue(it.items.isEmpty())
            assertFalse(it.title.contains("111") || it.hasMore || it.isLoadingMore)
            assertNull(it.privateFeedEpoch)
            assertNull(it.paginationErrorMessage)
        }
        assertTrue(states.last().authGateRequired)
        assertEquals(1, requests.size)
    }

    private suspend fun TestScope.stopLoadedExplore(vm: ExploreViewModel) {
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectSection(expectMostRecentItem().availableSections.single { it.id == "my_saves" })
            advanceUntilIdle()
            assertEquals("111", expectMostRecentItem().items.single().id)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        assertTrue(vm.uiState.value.items.isEmpty())
    }

    @Test
    fun stoppedExploreNeverEmitsCachedPageAfterCookieDeletion() = runTest(main.dispatcher) {
        signIn("111")
        val vm = explore()
        stopLoadedExplore(vm)
        expireCookieWithoutChangingEpoch()
        val states = record(vm.uiState)
        advanceUntilIdle()
        assertLockedExplore(states)
        assertEquals(1, requests.size)
    }

    @Test
    fun staleCookieSummaryAndAnonymousSuccessNeverPublishExploreItems() = runTest(main.dispatcher) {
        signIn("111")
        val vm = explore()
        stopLoadedExplore(vm)
        // The jar no longer sends the expired cookie, but the expiry-free summary still looks signed in.
        accountHeader = """<a href="/login">login</a>"""
        firstId = "444"
        assertTrue(plugin.authProvider.currentAuthState().isAuthenticated)
        val states = record(vm.uiState)
        advanceUntilIdle()
        assertLockedExplore(states)
        assertEquals(2, requests.size)
        assertFalse(requests.last().allowCache)
    }

    private fun assertLockedExplore(states: List<ExploreUiState>) {
        states.forEach {
            assertTrue(it.items.isEmpty())
            assertNull(it.pageTitle)
            assertFalse(it.hasMore || it.isLoadingMore)
            assertNull(it.privateFeedEpoch)
            assertNull(it.paginationErrorMessage)
        }
        assertTrue(states.last().authGateRequired)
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
        stopLoadedFeed(vm)
        val states = record(vm.uiState)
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
    fun sameSessionExploreRefetchesOnlyFirstPageAfterSuccessfulRecheck() = runTest(main.dispatcher) {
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
        firstId = "444"
        val states = record(vm.uiState)
        runCurrent()
        try {
            assertEquals(2, requests.size)
            assertTrue(states.last().isLoading)
            assertTrue(states.all { it.items.isEmpty() && it.pageTitle == null && it.privateFeedEpoch == null && !it.hasMore })
        } finally {
            release.complete(Unit)
        }
        advanceUntilIdle()
        assertTrue(states.all { it.currentPage == 1 && it.items.all { card -> card.id == "444" } })
        assertTrue(states.all { it.pageTitle == null || it.pageTitle == "list-444" })
        assertEquals("444", states.last().items.single().id)
        assertEquals("list-444", states.last().pageTitle)
        assertFreshFirstPageRequest()
    }

    @Test
    fun sameSessionFeedRefetchesOnlyFirstPageWithoutReplay() = runTest(main.dispatcher) {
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
        firstId = "444"
        val states = record(vm.uiState)
        advanceUntilIdle()
        assertTrue(states.all { it.currentPage == 1 && it.items.all { card -> card.id == "444" } })
        assertTrue(states.none { it.title == "list-111" || it.title == "list-333" })
        assertEquals("444", states.last().items.single().id)
        assertEquals("list-444", states.last().title)
        assertFreshFirstPageRequest()
    }

    private fun assertFreshFirstPageRequest() {
        assertEquals(3, requests.size)
        assertEquals(requests.first().url, requests.last().url)
        assertTrue(requests.last().url.endsWith("/user/111/saves"))
        assertTrue(requests.all { !it.allowCache && it.authEpoch == sessions.authEpoch(plugin.id) })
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
            assertEquals(epoch + 1, sessions.authEpoch(plugin.id))
            assertTrue(sessions.sessionExpired(plugin.id))
            assertFalse(sessions.hasSession(plugin.id))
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
