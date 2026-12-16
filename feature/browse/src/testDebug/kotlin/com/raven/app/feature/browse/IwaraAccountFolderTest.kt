package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.toSiteFeedRoute
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.video.IwaraSitePlugin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IwaraAccountFolderTest {
    @get:Rule val main = MainDispatcherRule()

    @Test fun playlistPagesAreBoundToTheSelectionAndClearedOnAccountSwitch() = runTest(main.dispatcher) {
        val store = InMemorySiteSessionStore()
        val http = object : HttpClientAdapter {
            var calls = 0
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                calls++
                assertFalse(request.allowCache)
                val data = when {
                    request.url.endsWith("/user") -> """{"user":{"id":"me"}}"""
                    request.url.contains("/playlists?user=me") ->
                        """{"count":1,"page":0,"limit":20,"results":[{"id":"raw-id","title":"Private"}]}"""
                    else -> {
                        assertTrue(request.url.contains("/playlist/raw-id?"))
                        val page = request.url.substringAfter("page=").substringBefore("&").toInt()
                        """{"count":2,"page":$page,"limit":1,"results":[{"id":"video$page","title":"Item $page"}]}"""
                    }
                }
                return SiteHttpResponse(200, request.url, body = data.toByteArray())
            }
        }
        val plugin = IwaraSitePlugin(http, store)
        store.saveBearerToken(plugin.id, "first")
        val folders = plugin.accountFolders
        val key = folders.list(1).folders.single().id
        val route = folders.section.copy(category = key).toSiteFeedRoute(plugin.id)
        assertFalse(route.toString().contains("Private") || route.toString().contains("raw-id"))
        val harness = BrowseTestHarness(main.dispatcher)
        val vm = SiteFeedViewModel(
            route, SiteRegistry(listOf(plugin)), harness.preferencesRepository, harness.historyRepository,
            harness.shelfRepository, harness.subscriptionRepository, harness.dispatchers,
            SiteFeedViewModelDependencies(sessionStore = store),
        )
        vm.uiState.test {
            advanceUntilIdle()
            val first = expectMostRecentItem()
            assertEquals("video0", first.items.single().id)
            assertEquals(1, first.availableSorts.size)
            assertTrue(first.hasMore)
            vm.loadNextPage()
            advanceUntilIdle()
            assertEquals(listOf("video0", "video1"), expectMostRecentItem().items.map { it.id })
            store.saveBearerToken(plugin.id, "second")
            advanceUntilIdle()
            val next = expectMostRecentItem()
            assertTrue(next.items.isEmpty())
            assertNull(next.privateFeedEpoch)
            assertFalse(next.hasMore)
            assertEquals(4, http.calls)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
