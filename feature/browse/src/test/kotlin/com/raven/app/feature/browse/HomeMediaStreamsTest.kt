package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteCatalog
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

internal fun BrowseTestHarness.homeViewModel(registry: SiteRegistry, store: InMemorySiteSessionStore) = HomeViewModel(
    registry, preferencesRepository, historyRepository, favoriteRepository, shelfRepository, browsePositionRepository,
    dispatchers, HomeViewModelDependencies(sessionStore = store),
)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeMediaStreamsTest {
    @get:Rule val main = MainDispatcherRule()
    private val site = SiteId.IWARA
    private val video = MediaKind.VIDEO
    private val gallery = MediaKind.PHOTO
    private val store = InMemorySiteSessionStore()
    private val loads = mutableListOf<MediaKind>()
    private val pages = mutableListOf<FeedRequest>()
    private val search = mediaSearchSite()
    private val harness = BrowseTestHarness(main.dispatcher)
    private val ordinary = FakeSitePlugin(search.descriptor.copy(id = SiteId.R34V), homeHandler = { HomeFeed(SiteId.R34V) })
    private val plugin = object : SitePlugin by search {
        override val descriptor = search.descriptor.copy(sections = listOf(SiteSectionSpec("personal", "Private", requiresAuth = true)))
        override val feedSource = object : FeedSource {
            override val supportedHomeKinds = setOf(video, gallery)
            override suspend fun loadHome(language: ComicLanguage): HomeFeed = error("Untyped home")
            override suspend fun loadHome(language: ComicLanguage, mediaKind: MediaKind): HomeFeed {
                loads += mediaKind
                beforeHome(mediaKind)
                val section = if (mediaKind == video) "latest" else "images"
                return HomeFeed(
                    site, primaryFeedRequest = FeedRequest(site, section = section, mediaKind = mediaKind),
                    primaryFeedPage = FeedPage(listOf(sampleMediaItem(site, "first", mediaKind)), nextPage = 2, nextCursor = "a", hasMore = true),
                )
            }
            override suspend fun loadFeed(request: FeedRequest): FeedPage {
                pages += request
                beforePage(request)
                val item = sampleMediaItem(site, "page${request.page}", requireNotNull(request.mediaKind))
                return if (request.page == 2) FeedPage(listOf(item), nextPage = 4, nextCursor = "b", hasMore = true) else FeedPage(listOf(item))
            }
        }
    }
    private var beforeHome: suspend (MediaKind) -> Unit = {}
    private var beforePage: suspend (FeedRequest) -> Unit = {}
    private val registry = SiteRegistry(listOf(plugin, ordinary))
    private fun route(kind: MediaKind) = RavenRoute.Search(sourceSiteId = site.value, initialMediaKind = kind.name)

    private suspend fun home(): HomeViewModel {
        harness.preferencesRepository.sites.selectActiveSiteAndRecordOpen(site)
        return harness.homeViewModel(registry, store)
    }

    @Test fun returningToDefaultVideoUpdatesOnlyTheMatchingHomeDraft() = runTest(main.dispatcher) {
        val vm = home()
        val other = FakeSitePlugin(ordinary.descriptor, searchKinds = setOf(video, gallery), searchHandler = { FeedPage(emptyList()) })
        val route = route(video)
        fun open() = harness.searchViewModel(listOf(search, other), route, vm.homeSearchContext(route))
        fun reopenedQuery() = open().session.input.value.query
        vm.uiState.test {
            advanceUntilIdle()
            val editor = open()
            editor.uiState.test {
                editor.updateQuery("A")
                editor.submitSearch()
                advanceUntilIdle()
                editor.setMode(SearchMode.CROSS_SITE)
                advanceUntilIdle()
                assertNull(search.searchRequests.last().mediaKind)
                editor.updateQuery("cross")
                assertEquals("A", reopenedQuery())
                editor.setMode(SearchMode.SINGLE_SITE)
                advanceUntilIdle()
                assertEquals(video, expectMostRecentItem().effectiveMediaKind)
                assertEquals(video, search.searchRequests.last().mediaKind)
                editor.clearQuery()
                assertEquals("", reopenedQuery())
                editor.updateQuery("B")
                assertEquals("B", reopenedQuery())
                editor.submitSearch()
                advanceUntilIdle()
                assertEquals("B", search.searchRequests.last().query)
                assertEquals("B", reopenedQuery())
                editor.selectMediaKind(gallery)
                editor.updateQuery("gallery only")
                assertEquals("B", reopenedQuery())
                editor.selectActiveSite(other.id)
                editor.updateQuery("other site")
                editor.submitSearch()
                advanceUntilIdle()
                assertEquals(video, other.searchRequests.last().mediaKind)
                assertEquals("B", reopenedQuery())
                cancelAndIgnoreRemainingEvents()
            }
            harness.preferencesRepository.privacy.setIncognitoMode(true)
            advanceUntilIdle()
            open().updateQuery("private")
            assertEquals("", reopenedQuery())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test fun pageCursorPositionAndTypedDraftSurviveSwitchAndSearchButNotClear() = runTest(main.dispatcher) {
        val vm = home()
        fun open(kind: MediaKind, route: RavenRoute.Search = route(kind)) =
            harness.searchViewModel(registry.allPlugins(), route, requireNotNull(vm.homeSearchContext(route)))
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(listOf(video), loads)
            vm.selectMediaKind(gallery)
            advanceUntilIdle()
            vm.loadNextPage()
            advanceUntilIdle()
            assertEquals("images", pages.single().section)
            assertEquals("a", pages.single().cursor)
            vm.saveBrowsePosition("page2")
            advanceUntilIdle()
            open(gallery).updateQuery("photo draft")
            vm.selectMediaKind(video)
            advanceUntilIdle()
            assertNull(vm.uiState.value.restoredPosition)
            assertNull(vm.homeSearchContext(route(gallery)))
            val videoSearch = open(video)
            videoSearch.updateQuery("movie")
            videoSearch.submitSearch()
            advanceUntilIdle()
            assertEquals(video, search.searchRequests.single().mediaKind)
            videoSearch.setMode(SearchMode.CROSS_SITE)
            videoSearch.updateQuery("not a home draft")
            advanceUntilIdle()
            assertEquals("movie", open(video).session.input.value.query)
            vm.selectMediaKind(gallery)
            advanceUntilIdle()
            val restored = expectMostRecentItem()
            assertEquals(2, restored.currentPage)
            assertEquals(listOf("first", "page2"), restored.primaryItems.map { it.id })
            assertTrue(restored.primaryItems.all { it.kind == gallery })
            assertEquals("page2", restored.restoredPosition?.workId)
            assertEquals("home:iwara:ALL:PHOTO", restored.restoredPosition?.positionKey)
            assertEquals("home:iwara:ALL", HomeViewModel.homePositionKey(site, ComicLanguage.ALL))
            val photoSearch = open(gallery)
            assertEquals("photo draft", photoSearch.session.input.value.query)
            assertEquals("", photoSearch.session.input.value.submittedQuery)
            photoSearch.clearQuery()
            assertEquals("", open(gallery).session.input.value.query)
            val similar = open(gallery, route(gallery).copy(initialQuery = "sky"))
            assertEquals("sky", similar.session.input.value.query)
            vm.loadNextPage()
            advanceUntilIdle()
            assertEquals(listOf(video, gallery), loads)
            assertEquals(4, pages.last().page)
            assertEquals("b", pages.last().cursor)
            assertFalse(vm.uiState.value.hasMore)
            assertEquals(gallery, search.searchRequests.last().mediaKind)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test fun lateHomeAndPageCannotOverwriteAnotherStream() = runTest(main.dispatcher) {
        val pending = CompletableDeferred<Unit>()
        val append = CompletableDeferred<Unit>()
        beforeHome = { if (it == video) withContext(NonCancellable) { pending.await() } }
        beforePage = { withContext(NonCancellable) { append.await() } }
        val vm = home()
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectMediaKind(gallery)
            advanceUntilIdle()
            pending.complete(Unit)
            advanceUntilIdle()
            assertEquals(gallery, vm.uiState.value.primaryItems.single().kind)
            vm.loadNextPage()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isLoadingMore)
            vm.selectMediaKind(video)
            advanceUntilIdle()
            append.complete(Unit)
            advanceUntilIdle()
            assertEquals(video, vm.uiState.value.primaryItems.single().kind)
            vm.selectMediaKind(gallery)
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.currentPage)
            assertFalse(vm.uiState.value.isLoadingMore)
            vm.loadNextPage()
            advanceUntilIdle()
            assertEquals(listOf(2, 2), pages.map { it.page })
            assertEquals(2, vm.uiState.value.currentPage)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test fun sessionBoundariesEvictBothStreamsEvenWhileHomeIsStopped() = runTest(main.dispatcher) {
        val vm = home()
        vm.uiState.test {
            advanceUntilIdle()
            requireNotNull(vm.homeSearchContext(route(video))).query = "old"
            vm.selectMediaKind(gallery)
            advanceUntilIdle()
            cancelAndIgnoreRemainingEvents()
        }
        advanceTimeBy(6_000)
        store.saveBearerToken(site, "fixture", "b")
        advanceUntilIdle()
        assertEquals(listOf(video, gallery), loads)
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(listOf(video, gallery, video), loads)
            assertEquals("", vm.homeSearchContext(route(video))?.query)
            vm.selectMediaKind(gallery)
            advanceUntilIdle()
            registry.install(SiteCatalog(listOf(plugin, ordinary), versions = mapOf(site to 2L)))
            advanceUntilIdle()
            assertEquals(video, vm.uiState.value.mediaKind)
            vm.selectSite(ordinary.id)
            advanceUntilIdle()
            vm.selectMediaKind(gallery)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.mediaKinds.isEmpty())
            assertNull(vm.uiState.value.searchKind)
            assertEquals(1, ordinary.homeRequests.size)
            vm.selectSite(site)
            advanceUntilIdle()
            harness.preferencesRepository.privacy.setIncognitoMode(true)
            advanceUntilIdle()
            assertNull(vm.homeSearchContext(route(video)))
            vm.selectMediaKind(gallery)
            advanceUntilIdle()
            vm.saveBrowsePosition("private", 3)
            advanceUntilIdle()
            assertNull(harness.browsePositionRepository.observe("home:iwara:ALL:PHOTO").first())
            vm.selectMediaKind(video)
            advanceUntilIdle()
            assertEquals(listOf(gallery, video), loads.takeLast(2))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test fun unlockedShortcutCannotAuthorizeTheDestinationAfterAccessExpires() = runTest(main.dispatcher) {
        val vm = home()
        vm.uiState.test {
            advanceUntilIdle()
            val preview = expectMostRecentItem()
            val section = preview.featuredSections.single()
            assertTrue(section.requiresAuth)
            assertFalse(preview.channelAccess.isLocked(section))
            search.isAuthenticated = false
            val destination = SiteFeedViewModel(
                RavenRoute.SiteFeed(site.value, section = section.id, mediaKind = video.name), registry,
                harness.preferencesRepository, harness.historyRepository, harness.shelfRepository,
                harness.subscriptionRepository, harness.dispatchers, SiteFeedViewModelDependencies(sessionStore = store),
            )
            destination.uiState.test {
                advanceUntilIdle()
                assertTrue(expectMostRecentItem().authGateRequired)
                assertTrue(pages.isEmpty())
                cancelAndIgnoreRemainingEvents()
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test fun homeAndSearchRequireIndependentOptIn() = runTest(main.dispatcher) {
        assertTrue(search.homeKinds().isEmpty())
        val noSearch = object : SitePlugin by plugin { override val searchSource = null }
        registry.install(SiteCatalog(listOf(noSearch)))
        val vm = home()
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectMediaKind(gallery)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isGalleryHome)
            assertNull(vm.uiState.value.searchKind)
            assertNull(vm.homeSearchContext(route(gallery)))
            cancelAndIgnoreRemainingEvents()
        }
    }
}
