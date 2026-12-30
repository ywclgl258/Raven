package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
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
    fun `default search follows shared login without querying both galleries or changing preferences`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val sessions = InMemorySiteSessionStore()
        val public = gallery(SiteId.EHENTAI)
        val gated = gallery(SiteId.EXHENTAI)
        val vm = harness.viewModel(sessions, public, gated, route = RavenRoute.Search(crossSite = true))
        vm.uiState.test {
            advanceUntilIdle()
            assertTrue(public.id in expectMostRecentItem().selectedCrossSiteIds)
            gated.isAuthenticated = true
            sessions.saveCookies(public.id, mapOf("test-session" to "signed-in"))
            advanceUntilIdle()
            assertEquals(listOf(gated.id), expectMostRecentItem().selectedCrossSiteIds)
            vm.updateQuery("first")
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals(listOf(gated.id), expectMostRecentItem().crossSiteMediaItems.map { it.siteId })
            assertTrue(public.searchRequests.isEmpty())
            gated.isAuthenticated = false
            sessions.clearSite(public.id)
            advanceUntilIdle()
            assertTrue(public.id in expectMostRecentItem().selectedCrossSiteIds)
            vm.updateQuery("second")
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals(listOf("second"), public.searchRequests.map { it.query })
            assertTrue(harness.preferencesRepository.currentSettings().crossSearchSiteIds.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `comic shortcut tries the gated gallery first and falls back only on failure`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val public = gallery(SiteId.EHENTAI)
        val gated = gallery(SiteId.EXHENTAI) {
            if (it == "denied") throw SiteException.AuthRequired("Access denied", SiteId.EXHENTAI)
            FeedPage(emptyList())
        }.apply { isAuthenticated = true }
        val route = RavenRoute.Search(initialQuery = "empty", crossSite = true, initialMediaKind = MediaKind.COMIC.name)
        val sessions = InMemorySiteSessionStore()
        val vm = harness.viewModel(sessions, public, gated, route = route)
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(listOf(gated.id), expectMostRecentItem().selectedCrossSiteIds)
            assertTrue(public.searchRequests.isEmpty())
            vm.updateQuery("denied")
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals(listOf("empty", "denied"), gated.searchRequests.map { it.query })
            assertEquals(listOf("denied"), public.searchRequests.map { it.query })
            assertEquals(listOf(public.id), expectMostRecentItem().crossSiteMediaItems.map { it.siteId })
            sessions.saveCookies(public.id, mapOf("test-session" to "replacement"))
            advanceUntilIdle()
            assertEquals(listOf(gated.id), expectMostRecentItem().selectedCrossSiteIds)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saved searches never expand an explicit restricted scope on access failure`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val public = gallery(SiteId.EHENTAI)
        val gated = gallery(SiteId.EXHENTAI) {
            throw SiteException.AuthRequired("Access denied", SiteId.EXHENTAI)
        }.apply { isAuthenticated = true }
        val vm = harness.viewModel(InMemorySiteSessionStore(), public, gated, route = RavenRoute.Search(crossSite = true))
        vm.uiState.test {
            advanceUntilIdle()
            val saved = SavedSearch("saved", "Gallery", query = "saved", siteIds = listOf(gated.id))
            vm.applySavedSearch(saved)
            advanceUntilIdle()
            assertEquals(CrossSiteStatus.AUTH_REQUIRED, expectMostRecentItem().crossSiteBuckets.single().status)
            assertTrue(public.searchRequests.isEmpty())
            vm.applySavedSearch(saved.copy(siteIds = listOf(gated.id, public.id)))
            advanceUntilIdle()
            assertEquals(setOf(gated.id, public.id), expectMostRecentItem().selectedCrossSiteIds.toSet())
            assertEquals(listOf("saved"), public.searchRequests.map { it.query })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `manual gallery selection overrides automatic preference even when both are all available sites`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val public = gallery(SiteId.EHENTAI)
        val gated = gallery(SiteId.EXHENTAI).apply { isAuthenticated = true }
        val vm = harness.viewModel(InMemorySiteSessionStore(), public, gated, route = RavenRoute.Search(crossSite = true))
        vm.uiState.test {
            advanceUntilIdle()
            vm.toggleCrossSearchSite(public.id)
            advanceUntilIdle()
            assertEquals(setOf(gated.id, public.id), expectMostRecentItem().selectedCrossSiteIds.toSet())
            vm.applyCrossSearchSites(listOf(public.id))
            advanceUntilIdle()
            vm.updateQuery("public")
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals(listOf(public.id), expectMostRecentItem().selectedCrossSiteIds)
            assertTrue(gated.searchRequests.isEmpty())
            vm.selectAllCrossSearchSites()
            advanceUntilIdle()
            assertEquals(setOf(gated.id, public.id), expectMostRecentItem().selectedCrossSiteIds.toSet())
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun gallery(id: SiteId, search: (String?) -> FeedPage = { resultPage(id, "shared", 1) }) = FakeSitePlugin(
        descriptor = SiteDescriptor(id, id.value, primaryKind = MediaKind.COMIC, defaultHost = "${id.value}.example"),
        requiresAuthGateFlag = id != id.accountId,
        searchHandler = { search(it.query) },
    )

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

    @Test
    fun `single-site paging counts same-id videos as progress but not repeated cards`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val site = SiteId.XXCOSPLAY
        val album = sampleMediaItem(site, "work", MediaKind.PHOTO)
        val first = album.copy(kind = MediaKind.VIDEO, url = "${album.url}#video-1")
        val second = first.copy(url = "${album.url}#video-2")
        val repeat = first.copy(title = "New title", url = "${album.url}?ref=other#video-1")
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(site, "Mixed", primaryKind = MediaKind.PHOTO, defaultHost = "mixed.example"),
            searchHandler = { request ->
                when (request.page) {
                    1 -> FeedPage(listOf(album, album), nextPage = 2, hasMore = true)
                    2 -> FeedPage(listOf(album, first, repeat), nextPage = 3, hasMore = true)
                    else -> FeedPage(listOf(repeat, second))
                }
            },
        )
        val vm = harness.viewModel(InMemorySiteSessionStore(), plugin, route = RavenRoute.Search(initialQuery = "work"))
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(listOf(album), expectMostRecentItem().singleSiteItems)
            vm.loadNextSingleSitePage()
            advanceUntilIdle()
            val pageTwo = expectMostRecentItem()
            assertEquals(listOf(album, first), pageTwo.singleSiteItems)
            assertTrue(pageTwo.singleSiteHasMore)
            vm.loadNextSingleSitePage()
            advanceUntilIdle()
            assertEquals(listOf(album, first, second), expectMostRecentItem().singleSiteItems)
            assertEquals(listOf(1, 2, 3), plugin.searchRequests.map { it.page })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `pagination distinguishes repeated cards from advancing cursors and filtered pages`() {
        val first = sampleMediaItem(SiteId.IWARA, "42")
        val second = first.copy(kind = MediaKind.PHOTO)
        val revised = first.copy(title = "Changed")
        val before = listOf(first)
        val duplicate = FeedPage(listOf(revised), nextPage = 2, hasMore = true)
        val cases = listOf(
            duplicate to MergedFeedPage(before, false, false),
            duplicate.copy(nextCursor = "same") to MergedFeedPage(before, false, false),
            duplicate.copy(nextCursor = "changed") to MergedFeedPage(before, true, false),
            duplicate.copy(items = emptyList()) to MergedFeedPage(before, true, true),
            duplicate.copy(items = emptyList(), nextPage = 1) to MergedFeedPage(before, false, false),
            duplicate.copy(items = listOf(revised, second, second)) to MergedFeedPage(before + second, true, false),
            duplicate.copy(items = listOf(second), hasMore = false) to MergedFeedPage(before + second, false, false),
        )
        for ((page, expected) in cases) {
            assertEquals(expected, mergeFeedPage(before, page, 1, "same"))
            if (RustParsers.available) {
                val changed = page.nextCursor != null && page.nextCursor != "same"
                assertEquals(expected, nativeMergeFeedPage(before, page, 1, changed))
            }
        }
        if (RustParsers.available) {
            val order = listOf("hidden", second.browseKey, first.browseKey, first.browseKey, first.browseKey)
            assertEquals(listOf(second, revised, revised, revised), nativeVisibleSearchOrder(listOf(first, second, revised), order))
        }
        assertEquals(FeedSort.RELEVANCE, resolveSearchServerSort(emptyList(), FeedSort.DEFAULT))
        assertEquals(FeedSort.LIKES, resolveSearchServerSort(emptyList(), FeedSort.LIKES))
        assertEquals(FeedSort.NEWEST, resolveSearchServerSort(listOf(FeedSort.NEWEST, FeedSort.RELEVANCE), FeedSort.OLDEST))
        assertEquals(FeedSort.RATING, resolveSearchServerSort(listOf(FeedSort.VIEWS, FeedSort.RATING), FeedSort.LIKES))
        assertEquals(FeedSort.POPULAR, resolveSearchServerSort(listOf(FeedSort.NEWEST, FeedSort.POPULAR), FeedSort.TRENDING))
        assertEquals(
            listOf(FeedSort.OLDEST, FeedSort.VIEWS, FeedSort.LIKES),
            localSearchFallbackSorts(MediaKind.COMIC, listOf(FeedSort.NEWEST, FeedSort.RATING)),
        )
        assertEquals(
            listOf(FeedSort.NEWEST, FeedSort.OLDEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.RATING, FeedSort.DURATION),
            localSearchFallbackSorts(MediaKind.VIDEO, listOf(FeedSort.RELEVANCE)),
        )
    }

    @Test
    fun `embedded clip numbers belong to their parent paths not mirrors or tracking queries`() {
        val clip = sampleMediaItem(SiteId.XXCOSPLAY, "video-1").copy(url = "https://a.example/albums/one#video-1")
        val mirror = clip.copy(url = "https://b.example/albums/./one/?ref=channel#VIDEO-1")
        val other = clip.copy(url = "https://a.example/albums/two#video-1")
        assertEquals(clip.compositeKey, other.compositeKey)
        assertEquals(listOf(clip, other), mergeUniqueMediaItems(listOf(clip), listOf(mirror, other, other)))
    }

    @Test
    fun `cross-site arrival order and interleaving preserve both kinds and append each work once`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val photo = sampleMediaItem(SiteId.IWARA, "42", MediaKind.PHOTO)
        val video = sampleMediaItem(SiteId.IWARA, "42")
        val other = sampleMediaItem(SiteId.R34V, "42")
        val more = sampleMediaItem(SiteId.IWARA, "43")
        val mixed = FakeSitePlugin(
            descriptor = SiteDescriptor(photo.siteId, "Mixed", primaryKind = MediaKind.VIDEO, defaultHost = "mixed.example"),
            searchHandler = {
                if (it.page == 1) FeedPage(listOf(photo, video, photo), nextPage = 2, hasMore = true)
                else FeedPage(listOf(video, more, more))
            },
        )
        val single = FakeSitePlugin(
            descriptor = SiteDescriptor(other.siteId, "Other", primaryKind = MediaKind.VIDEO, defaultHost = "other.example"),
            searchHandler = { FeedPage(listOf(other)) },
        )
        val vm = harness.viewModel(
            InMemorySiteSessionStore(), mixed, single, route = RavenRoute.Search(initialQuery = "work", crossSite = true),
        )
        vm.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            val results = initial.crossSiteMediaItems
            assertEquals(listOf(photo, video), results.filter { it.siteId == mixed.id })
            assertEquals(listOf(other), results.filter { it.siteId == single.id })
            assertEquals(results.toSet(), interleaveCrossSiteBuckets(initial.crossSiteBuckets).toSet())
            vm.loadMoreCrossSite(mixed.id)
            advanceUntilIdle()
            assertEquals(results + more, expectMostRecentItem().crossSiteMediaItems)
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
