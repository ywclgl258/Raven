package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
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
class StaleSearchPaginationContractTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun search_stale_page_cannot_merge() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val delayed = DelayedPagination()
        val vm = harness.searchViewModel(
            listOf(delayed.site),
            RavenRoute.Search(initialQuery = "first", crossSite = true),
        )

        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(listOf("first-item"), expectMostRecentItem().crossSiteMediaItems.map { it.id })
            try {
                vm.loadMoreCrossSite(delayed.site.id)
                advanceUntilIdle()
                assertTrue(delayed.started.isCompleted)
                assertTrue(expectMostRecentItem().crossSiteBuckets.single().isLoadingMore)

                vm.updateQuery("second")
                vm.submitSearch()
                advanceUntilIdle()
                assertEquals(listOf("fresh-item"), expectMostRecentItem().crossSiteMediaItems.map { it.id })
            } finally {
                delayed.release.complete(Unit)
            }
            advanceUntilIdle()
            assertTrue(delayed.returned.isCompleted)
            val state = vm.uiState.value
            val bucket = state.crossSiteBuckets.single()
            assertEquals(delayed.site.id, bucket.site.id)
            assertEquals(listOf("fresh-item"), state.crossSiteMediaItems.map { it.id })
            assertEquals(listOf("fresh-item"), bucket.items.map { it.id })
            assertFalse(bucket.isLoadingMore)
            assertEquals(1, bucket.currentPage)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun search_stale_site_switch_pagination_cannot_merge() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val delayed = DelayedPagination()
        val other = FakeSitePlugin(
            descriptor = SiteDescriptor(SiteId.R34V, "Other", primaryKind = MediaKind.VIDEO, defaultHost = "other.example"),
            searchHandler = { FeedPage(listOf(sampleMediaItem(it.siteId, "fresh-item"))) },
        )
        harness.preferencesRepository.sites.setActiveSiteId(delayed.site.id)
        val vm = harness.searchViewModel(listOf(delayed.site, other), RavenRoute.Search(initialQuery = "first"))

        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(listOf("first-item"), expectMostRecentItem().singleSiteItems.map { it.id })
            try {
                vm.loadNextSingleSitePage()
                advanceUntilIdle()
                assertTrue(delayed.started.isCompleted)
                assertTrue(expectMostRecentItem().singleSiteLoadingMore)

                vm.selectActiveSite(other.id)
                advanceUntilIdle()
                assertEquals(listOf("fresh-item"), expectMostRecentItem().singleSiteItems.map { it.id })
            } finally {
                delayed.release.complete(Unit)
            }
            advanceUntilIdle()
            assertTrue(delayed.returned.isCompleted)
            val state = vm.uiState.value
            assertEquals(other.id, state.activeSite?.id)
            assertEquals(listOf("fresh-item"), state.singleSiteItems.map { it.id })
            assertEquals(other.id, state.singleSiteItems.single().siteId)
            assertFalse(state.singleSiteLoadingMore)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private class DelayedPagination {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        val site = mediaSearchSite { request ->
            when (request.query to request.page) {
                "first" to 1 -> FeedPage(
                    listOf(sampleMediaItem(request.siteId, "first-item")),
                    nextPage = 2,
                    hasMore = true,
                )
                "first" to 2 -> {
                    started.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                    FeedPage(listOf(sampleMediaItem(request.siteId, "stale-page-2"))).also {
                        returned.complete(Unit)
                    }
                }
                "second" to 1 -> FeedPage(listOf(sampleMediaItem(request.siteId, "fresh-item")))
                else -> error("Unexpected search request ${request.query} page ${request.page}")
            }
        }
    }
}
