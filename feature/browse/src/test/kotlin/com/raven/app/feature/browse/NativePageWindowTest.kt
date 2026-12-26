package com.raven.app.feature.browse

import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NativePageWindowTest {
    @Test
    fun cursorOnlyContinuationsPreserveOpaqueTokensAndStopOnCycle() = runTest {
        val epochs = PageEpochs(1, 2, 3)
        val paging = BrowseFeedPaging(emptyList(), 1, 2, "初始", true)
        val seen = mutableListOf<String?>()
        assertTrue(paging.load(epochs, { epochs }, { page, cursor ->
            assertEquals(2, page)
            seen += cursor
            val next = if (cursor == "初始") "续\uD83D\uDE80页" else "初始"
            FeedPage(emptyList(), hasMore = true, nextPage = page, nextCursor = next)
        }, maxSkips = 4) { _, _ -> true })
        assertEquals(listOf("初始", "续\uD83D\uDE80页"), seen)
        assertEquals(2, paging.page)
        assertFalse(paging.hasMore)
    }

    @Test
    fun nonWireCursorsStayWithTheHostAndRespectTheSameSkipBudget() = runTest {
        val epochs = PageEpochs(1, 2, 3)
        for (opaque in listOf("x".repeat(262_145), "unpaired\uD800")) {
            val paging = BrowseFeedPaging(emptyList(), 1, null, "initial", true)
            val seen = mutableListOf<String?>()
            assertTrue(paging.load(epochs, { epochs }, { _, cursor ->
                seen += cursor
                FeedPage(emptyList(), hasMore = true, nextCursor = if (cursor == "initial") opaque else "saved")
            }, maxSkips = 1) { _, _ -> true })
            assertEquals(listOf("initial", opaque), seen)
            assertTrue(paging.hasMore)
            assertEquals("saved", paging.cursor)
        }
    }

    @Test
    fun advancingByNumberResetsCursorHistoryAndChecksEpochsOncePerResponse() = runTest {
        val paging = BrowseFeedPaging(emptyList(), 0, null, "a", true)
        val epochs = PageEpochs(1, 2, 3)
        var checks = 0
        assertTrue(paging.load(epochs, { checks++; epochs }, { page, _ ->
            when (page) {
                1 -> FeedPage(emptyList(), hasMore = true, nextCursor = "b")
                2 -> FeedPage(emptyList(), hasMore = true, nextPage = 4)
                4 -> FeedPage(emptyList(), hasMore = true, nextCursor = "a")
                5 -> FeedPage(emptyList(), hasMore = false)
                else -> error("Unexpected page $page")
            }
        }, maxSkips = 4) { _, _ -> true })
        assertEquals(4, checks)
        assertEquals(5, paging.page)
        assertFalse(paging.hasMore)
    }

    @Test
    fun cyclingCursorsStopEmptyPagesButCanRepeatForNewItems() = runTest {
        val paging = BrowseFeedPaging(emptyList(), 1, null, "first", true)
        val epochs = PageEpochs(1, 2, 3)
        val seen = mutableListOf<String?>()
        assertTrue(paging.load(epochs, { epochs }, { _, token ->
            seen.add(token)
            FeedPage(emptyList(), hasMore = true, nextCursor = if (token == "first") "other" else "first")
        }, maxSkips = 4) { _, _ -> true })
        assertEquals(listOf("first", "other"), seen)
        assertFalse(paging.hasMore)

        val partitions = BrowseFeedPaging(emptyList(), 1, null, "partition", true)
        partitions.append(fetch = { _, token ->
            FeedPage(listOf(sampleMediaItem(SiteId.R34V, "next")), hasMore = true, nextCursor = token)
        })
        assertTrue(partitions.hasMore)
        assertEquals("partition", partitions.cursor)
    }

    @Test
    fun staleRouteDropsSingleAndCrossSiteResponsesAndClearsSpinners() = runTest {
        val route = MutableStateFlow(0L)
        val id = SiteId.R34V
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(id, "R34V", primaryKind = MediaKind.VIDEO, defaultHost = "rule34video.com"),
            searchHandler = {
                route.value++
                FeedPage(listOf(sampleMediaItem(id, "stale")))
            },
        )
        val sites = SiteRegistry(listOf(plugin))
        val dispatchers = BrowseTestHarness(StandardTestDispatcher(testScheduler)).dispatchers
        val single = SingleSiteSearchRunner(this, dispatchers, sites, { 1L }, routeEpoch = route)
        single.reset(id, loading = true)
        single.start(id, parseSearchTagExclusions("test"), SearchInputState(query = "test"), ComicLanguage.ALL, 1L)
        advanceUntilIdle()
        assertEquals(1L, route.value)
        assertTrue(single.current().rawItems.isEmpty())
        assertFalse(single.current().isLoading)

        val cross = CrossSiteSearchRunner(
            this, dispatchers, sites, { 1L }, sessionStore = null, networkConnected = null,
            onFallback = {}, routeEpoch = route,
        )
        cross.start(CrossSearchSelection(listOf(id)), SearchInputState(mode = SearchMode.CROSS_SITE, query = "test"), emptyMap(), 1L)
        advanceUntilIdle()
        assertEquals(2L, route.value)
        val bucket = cross.state.value.bucketsBySite.getValue(id)
        assertEquals(CrossSiteStatus.IDLE, bucket.status)
        assertTrue(bucket.items.isEmpty())
    }

    @Test
    fun homeAndExploreDiscardLatePagesAndReleaseLoadingState() = runTest {
        val route = MutableStateFlow(0L)
        val id = SiteId.R34V
        val harness = BrowseTestHarness(StandardTestDispatcher(testScheduler))
        val first = FeedPage(listOf(sampleMediaItem(id, "first")), hasMore = true, nextPage = 2, nextCursor = "accepted")
        val late = FeedPage(listOf(sampleMediaItem(id, "late")))
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(id, "R34V", primaryKind = MediaKind.VIDEO, defaultHost = "rule34video.com"),
            homeHandler = {
                route.value++
                HomeFeed(id, primaryFeedPage = late)
            },
            feedHandler = { request ->
                route.value++
                if (request.page == 2) throw java.io.IOException("late error")
                late
            },
        )
        val registry = SiteRegistry(listOf(plugin))
        val sites = BrowseSiteSelection(registry, null, harness.preferencesRepository, this)
        val home = HomeFeedLoader(
            this, harness.dispatchers, registry, sites, harness.preferencesRepository, null, null, routeEpoch = route,
        )
        val explore = ExploreFeedLoader(this, harness.dispatchers, registry, sites, ExploreFeedRequests(), null, routeEpoch = route)
        val homeKey = HomeFeedKey(id, ComicLanguage.ALL, 0, 0, false)
        val exploreKey = ExploreLoadKey(id, MediaKind.VIDEO, ExploreFilterState(), 0, true, false)
        home.loadIfNeeded(homeKey)
        advanceUntilIdle()
        explore.loadIfNeeded(exploreKey)
        advanceUntilIdle()
        assertEquals(2L, route.value)
        assertTrue(home.state.value.rawPrimaryItems.isEmpty())
        assertTrue(explore.state.value.rawItems.isEmpty())
        assertFalse(home.state.value.isLoading)
        assertFalse(explore.state.value.isLoading)

        home.state.value = home.state.value.copy(rawPrimaryItems = first.items, nextCursor = first.nextCursor, hasMore = true)
        explore.state.value = explore.state.value.copy(rawItems = first.items, nextCursor = first.nextCursor, hasMore = true)
        home.loadNextPage()
        advanceUntilIdle()
        explore.loadNextPage()
        advanceUntilIdle()
        assertEquals(4L, route.value)
        assertEquals(first.nextCursor, home.state.value.nextCursor)
        assertEquals(first.nextCursor, explore.state.value.nextCursor)
        assertFalse(home.state.value.isLoadingMore)
        assertFalse(explore.state.value.isLoadingMore)
        assertTrue(home.state.value.paginationErrorMessage == null)
        assertTrue(explore.state.value.paginationErrorMessage == null)
    }

    @Test
    fun staleAppendLeavesTheLastAcceptedCursorAndPageIntact() = runTest {
        val before = listOf(sampleMediaItem(SiteId.R34V, "first"))
        val paging = BrowseFeedPaging(before, 3, 7, "saved", true)
        val initial = PageEpochs(2, 4, 6)
        val accepted = paging.load(initial, current = { initial.copy(session = 5) }, fetch = { page, token ->
            assertEquals(7, page)
            assertEquals("saved", token)
            FeedPage(listOf(sampleMediaItem(SiteId.R34V, "late")), nextPage = 8, nextCursor = "invalid")
        }) { _, _ -> false }
        assertFalse(accepted)
        assertEquals(before, paging.items)
        assertEquals(3, paging.page)
        assertEquals("saved", paging.cursor)
        assertTrue(paging.hasMore)
    }
}
