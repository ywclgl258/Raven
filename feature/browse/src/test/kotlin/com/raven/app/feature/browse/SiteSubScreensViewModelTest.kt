package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SiteSubScreensViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `SiteFeedViewModel supports tag feed subscription toggle and sort switching`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "Rule34Video",
                    shortName = "R34V",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "rule34video.com",
                    feedSorts = listOf(FeedSort.NEWEST, FeedSort.VIEWS),
                    // 真实站点的 supportedScopes 派生自 descriptor；不声明 TAG 时标签筛选会被归一化降级。
                    searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
                ),
                feedHandler = { req ->
                    FeedPage(
                        items = listOf(sampleMediaItem(SiteId.R34V, "f_${req.sort.name}", MediaKind.VIDEO)),
                        hasMore = false,
                    )
                },
                searchHandler = { req ->
                    FeedPage(
                        items = listOf(sampleMediaItem(SiteId.R34V, "s_${req.query}_${req.sort.name}", MediaKind.VIDEO)),
                        hasMore = false,
                    )
                },
            )

            val vm = SiteFeedViewModel(
                route = RavenRoute.SiteFeed(
                    siteId = SiteId.R34V.value,
                    query = "blonde",
                    scope = SearchScope.TAG.name,
                ),
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                subscriptionRepository = harness.subscriptionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val loaded = expectMostRecentItem()
                assertTrue(loaded.canSubscribe)
                assertFalse(loaded.isSubscribed)
                assertEquals("标签：金发", loaded.title)
                assertEquals(listOf("s_blonde_DEFAULT"), loaded.items.map { it.id })

                vm.toggleSubscription()
                advanceUntilIdle()
                assertTrue(expectMostRecentItem().isSubscribed)

                vm.selectSort(FeedSort.VIEWS)
                advanceUntilIdle()
                assertEquals(listOf("s_blonde_VIEWS"), expectMostRecentItem().items.map { it.id })

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `tag feed subscription stores normalized label while keeping the raw slug`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.ASMR100,
                    displayName = "ASMR100",
                    shortName = "ASMR100",
                    primaryKind = MediaKind.AUDIO,
                    defaultHost = "asmr100.example",
                    searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
                ),
                feedHandler = { FeedPage(items = emptyList(), hasMore = false) },
                searchHandler = { FeedPage(items = emptyList(), hasMore = false) },
            )
            val vm = SiteFeedViewModel(
                route = RavenRoute.SiteFeed(
                    siteId = SiteId.ASMR100.value,
                    query = "# 雙子",
                    scope = SearchScope.TAG.name,
                    title = "# 雙子",
                ),
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                subscriptionRepository = harness.subscriptionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.toggleSubscription()
            advanceUntilIdle()

            val stored = harness.subscriptionRepository.observeAllSubscriptions().first().single()
            assertEquals("# 雙子", stored.slug)
            assertEquals("双子", stored.label)
            assertEquals(SearchScope.TAG, stored.scope)
        }

    @Test
    fun `tag feed fallbacks respect translateTags and keep author names verbatim`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            harness.preferencesRepository.sites.setTranslateTags(false)
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "Rule34Video",
                    shortName = "R34V",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "rule34video.com",
                    searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
                ),
                feedHandler = { FeedPage(items = emptyList(), hasMore = false) },
                searchHandler = { FeedPage(items = emptyList(), hasMore = false) },
            )
            fun viewModel(route: RavenRoute.SiteFeed) = SiteFeedViewModel(
                route = route,
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                subscriptionRepository = harness.subscriptionRepository,
                dispatchers = harness.dispatchers,
            )
            val tagVm = viewModel(
                RavenRoute.SiteFeed(siteId = SiteId.R34V.value, query = "blonde", scope = SearchScope.TAG.name),
            )
            val authorVm = viewModel(
                RavenRoute.SiteFeed(
                    siteId = SiteId.R34V.value,
                    query = "writer",
                    scope = SearchScope.AUTHOR.name,
                    title = "# 作者愛",
                ),
            )

            tagVm.toggleSubscription()
            authorVm.toggleSubscription()
            advanceUntilIdle()

            val stored = harness.subscriptionRepository.observeAllSubscriptions().first().associateBy { it.scope }
            assertEquals("blonde", stored[SearchScope.TAG]?.label)
            assertEquals("# 作者愛", stored[SearchScope.AUTHOR]?.label)
            assertEquals("writer", stored[SearchScope.AUTHOR]?.slug)
        }

    @Test
    fun `refresh cancels the old append and blocks pagination until new results publish`() = runTest(mainDispatcherRule.dispatcher) {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val appendStarted = CompletableDeferred<Unit>()
        val refreshStarted = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<Unit>()
        val releaseOldAppend = CompletableDeferred<Unit>()
        var firstPages = 0
        var appends = 0
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(SiteId.R34V, "R34V", "R34V", MediaKind.VIDEO, defaultHost = "rule34video.com"),
            feedHandler = { request ->
                val id = if (request.page == 1) {
                    if (++firstPages == 2) {
                        refreshStarted.complete(Unit)
                        releaseRefresh.await()
                    }
                    "first-$firstPages"
                } else {
                    if (++appends == 1) {
                        appendStarted.complete(Unit)
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { releaseOldAppend.await() }
                    }
                    "append-$appends"
                }
                FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, id)), hasMore = request.page == 1, nextPage = 2)
            },
        )
        val vm = SiteFeedViewModel(
            route = RavenRoute.SiteFeed(siteId = SiteId.R34V.value),
            siteRegistry = SiteRegistry(listOf(plugin)),
            preferencesRepository = harness.preferencesRepository,
            historyRepository = harness.historyRepository,
            shelfRepository = harness.shelfRepository,
            subscriptionRepository = harness.subscriptionRepository,
            dispatchers = harness.dispatchers,
        )

        vm.uiState.test {
            advanceUntilIdle()
            assertEquals("first-1", expectMostRecentItem().items.single().id)
            vm.loadNextPage()
            appendStarted.await()
            try {
                vm.refresh()
                refreshStarted.await()
                vm.loadNextPage()
                advanceUntilIdle()
                assertEquals(1, appends)
                releaseRefresh.complete(Unit)
                advanceUntilIdle()
                assertEquals("first-2", vm.uiState.value.items.single().id)
            } finally {
                releaseOldAppend.complete(Unit)
            }
            advanceUntilIdle()
            assertEquals("first-2", vm.uiState.value.items.single().id)
            vm.loadNextPage()
            advanceUntilIdle()
            assertEquals(listOf("first-2", "append-2"), vm.uiState.value.items.map { it.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `SiteDirectoryViewModel filters locally with Chinese tag translations and switches sections`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val dirSections = listOf(
                SiteSectionSpec(id = "tags", title = "标签", isDirectory = true),
                SiteSectionSpec(id = "models", title = "作者", isDirectory = true),
            )
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "Rule34Video",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "rule34video.com",
                    capabilities = setOf(SiteCapability.DIRECTORY),
                ),
                directoryHandler = { section, _, _ ->
                    when (section) {
                        "tags" -> listOf(
                            DirectoryEntry(SiteId.R34V, "blonde", "Blonde", "https://r34v.example/tags/blonde", SearchScope.TAG, itemCount = 1200),
                            DirectoryEntry(SiteId.R34V, "glasses", "Glasses", "https://r34v.example/tags/glasses", SearchScope.TAG, itemCount = 450),
                        )
                        else -> listOf(
                            DirectoryEntry(SiteId.R34V, "artist1", "Artist One", "https://r34v.example/models/artist1", SearchScope.AUTHOR),
                        )
                    }
                },
                directorySectionsList = dirSections,
            )

            val vm = SiteDirectoryViewModel(
                route = RavenRoute.SiteDirectory(siteId = SiteId.R34V.value, section = "tags"),
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val loaded = expectMostRecentItem()
                assertEquals(2, loaded.entries.size)
                assertEquals("金发", loaded.entries.first().displayTitle)

                // Local filter matches Chinese tag translation ("眼镜" -> "glasses")
                vm.updateFilterQuery("眼镜")
                advanceUntilIdle()
                val filtered = expectMostRecentItem()
                assertEquals(listOf("glasses"), filtered.entries.map { it.entry.id })

                // Switching section clears filter and loads models
                vm.selectSection("models")
                advanceUntilIdle()
                val models = expectMostRecentItem()
                assertEquals("", models.filterQuery)
                assertEquals(listOf("artist1"), models.entries.map { it.entry.id })

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `SiteDirectoryViewModel pages only with the query that produced page one`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val requests = mutableListOf<Triple<String, Int, String?>>()
            val dirSections = listOf(SiteSectionSpec(id = "tags", title = "标签", isDirectory = true))
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "Rule34Video",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "rule34video.com",
                    capabilities = setOf(SiteCapability.DIRECTORY),
                ),
                directoryHandler = { section, page, query ->
                    requests += Triple(section, page, query)
                    if (page <= 2) {
                        listOf(
                            DirectoryEntry(
                                SiteId.R34V,
                                "tag-$page",
                                "Directory alias $page",
                                "https://r34v.example/tags/tag-$page",
                                SearchScope.TAG,
                            ),
                        )
                    } else {
                        emptyList()
                    }
                },
                directorySectionsList = dirSections,
            )
            val vm = SiteDirectoryViewModel(
                route = RavenRoute.SiteDirectory(siteId = SiteId.R34V.value, section = "tags"),
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                assertEquals(Triple("tags", 1, null), requests.first())
                assertTrue(expectMostRecentItem().hasMore)

                // Page 2 keeps the same (null) remote query.
                vm.loadNextPage()
                advanceUntilIdle()
                assertEquals(Triple("tags", 2, null), requests.last())

                vm.updateFilterQuery("blonde")
                vm.submitRemoteFilter()
                advanceUntilIdle()
                assertEquals(Triple("tags", 1, "blonde"), requests.last())
                assertTrue(expectMostRecentItem().hasMore)

                vm.updateFilterQuery("new query")
                vm.loadNextPage()
                advanceUntilIdle()
                assertFalse(expectMostRecentItem().hasMore)
                assertEquals(Triple("tags", 1, "blonde"), requests.last())

                vm.updateFilterQuery("blonde")
                vm.loadNextPage()
                advanceUntilIdle()
                assertEquals(Triple("tags", 2, "blonde"), requests.last())
                assertEquals(listOf("tag-1", "tag-2"), expectMostRecentItem().entries.map { it.entry.id })

                vm.loadNextPage()
                advanceUntilIdle()
                assertEquals(Triple("tags", 3, "blonde"), requests.last())
                assertFalse(expectMostRecentItem().hasMore)

                // Clearing the box reloads the unfiltered first page instead of mixing queries.
                vm.updateFilterQuery("")
                advanceUntilIdle()
                assertEquals(Triple("tags", 1, null), requests.last())
                assertTrue(expectMostRecentItem().hasMore)

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `SiteFeedViewModel honors a share-link sort, page, media kind and include tags`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val requests = mutableListOf<com.raven.app.core.model.FeedRequest>()
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.IWARA,
                    displayName = "Iwara",
                    shortName = "Iwara",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "iwara.tv",
                    feedSorts = listOf(FeedSort.NEWEST, FeedSort.VIEWS),
                    sections = listOf(
                        SiteSectionSpec(id = "latest", title = "最新", mediaKind = MediaKind.VIDEO),
                        SiteSectionSpec(id = "images", title = "图集", mediaKind = MediaKind.PHOTO),
                    ),
                ),
                feedHandler = { req ->
                    requests += req
                    FeedPage(items = listOf(sampleMediaItem(SiteId.IWARA, "p_${req.page}", req.mediaKind ?: MediaKind.VIDEO)), hasMore = false)
                },
                searchHandler = { req ->
                    requests += req
                    FeedPage(items = listOf(sampleMediaItem(SiteId.IWARA, "s_${req.page}", req.mediaKind ?: MediaKind.VIDEO)), hasMore = false)
                },
            )

            // Simulates toSiteFeedRoute(FeedRequest(... image, page 3, VIEWS sort, tags a+b)).
            val vm = SiteFeedViewModel(
                route = RavenRoute.SiteFeed(
                    siteId = SiteId.IWARA.value,
                    section = "images",
                    scope = SearchScope.ALL.name,
                    sort = FeedSort.VIEWS.name,
                    page = 3,
                    mediaKind = MediaKind.PHOTO.name,
                    includeTags = listOf("a", "b"),
                ),
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                subscriptionRepository = harness.subscriptionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val first = requests.first()
                assertEquals(FeedSort.VIEWS, first.sort)
                assertEquals(3, first.page)
                assertEquals(MediaKind.PHOTO, first.mediaKind)
                assertEquals(AdvancedSearchFilters(includeTags = listOf("a", "b")), first.advancedFilters)
                assertEquals(MediaKind.PHOTO, expectMostRecentItem().effectiveMediaKind)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `SiteFunctionsViewModel aggregates site-scoped counts and updates language and reader mode`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            harness.favoriteRepository.add(
                FavoriteItem(
                    siteId = SiteId.NHENTAI,
                    targetId = "c1",
                    kind = FavoriteKind.COMIC,
                    title = "Book 1",
                    url = "https://nhentai.net/g/1/",
                    addedAt = 1L,
                ),
            )

            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.NHENTAI,
                    displayName = "nHentai",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "nhentai.net",
                    capabilities = setOf(SiteCapability.LANGUAGE_FILTER, SiteCapability.SEARCH),
                ),
            )

            val vm = SiteFunctionsViewModel(
                route = RavenRoute.SiteFunctions(siteId = SiteId.NHENTAI.value),
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                favoriteRepository = harness.favoriteRepository,
                downloadStateRepository = harness.downloadStateRepository,
                subscriptionRepository = harness.subscriptionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val initial = expectMostRecentItem()
                assertEquals(1, initial.favoriteCount)
                assertTrue(initial.supportsLanguageFilter)
                assertTrue(initial.supportsGalleryReader)
                assertEquals(ReaderMode.STRIP, initial.readerMode)

                vm.setComicLanguage(ComicLanguage.CHINESE_AND_JAPANESE)
                vm.setReaderMode(ReaderMode.RTL)
                advanceUntilIdle()

                val updated = expectMostRecentItem()
                assertEquals(ComicLanguage.CHINESE_AND_JAPANESE, updated.comicLanguage)
                assertEquals(ReaderMode.RTL, updated.readerMode)

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `setReaderMode preserves other site reader preference fields`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            harness.preferencesRepository.reader.saveReaderPreferences(
                ReaderPreferences(
                    siteId = SiteId.NHENTAI,
                    mediaId = null,
                    mode = ReaderMode.STRIP,
                    fit = ReaderFit.HEIGHT,
                    keepScreenOn = false,
                    cropPercent = 7,
                ),
            )
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.NHENTAI,
                    displayName = "nHentai",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "nhentai.net",
                ),
            )
            val vm = SiteFunctionsViewModel(
                route = RavenRoute.SiteFunctions(siteId = SiteId.NHENTAI.value),
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                favoriteRepository = harness.favoriteRepository,
                downloadStateRepository = harness.downloadStateRepository,
                subscriptionRepository = harness.subscriptionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.setReaderMode(ReaderMode.RTL)
            advanceUntilIdle()

            val saved = harness.preferencesRepository.reader.observeSiteReaderPreferences(SiteId.NHENTAI).first()
            assertNotNull(saved)
            assertEquals(ReaderMode.RTL, saved?.mode)
            assertEquals(ReaderFit.HEIGHT, saved?.fit)
            assertEquals(false, saved?.keepScreenOn)
            assertEquals(7, saved?.cropPercent)
        }

    @Test
    fun `invalid deep-link siteId does not crash directory view model`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val vm = SiteDirectoryViewModel(
                route = RavenRoute.SiteDirectory(siteId = "   ", section = ""),
                siteRegistry = SiteRegistry(emptyList()),
                preferencesRepository = harness.preferencesRepository,
                dispatchers = harness.dispatchers,
            )
            advanceUntilIdle()
            assertNull(vm.siteId)
            assertNull(vm.plugin)
        }

    @Test
    fun `SiteFeedViewModel downgrades an unsupported author scope instead of labelling it as author`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val requests = mutableListOf<FeedRequest>()
            // 站点未声明 AUTHOR：作者筛选无法生效，必须降级，不能只改标题。
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.MANWA2,
                    displayName = "漫蛙2",
                    shortName = "漫蛙2",
                    primaryKind = MediaKind.SERIAL_COMIC,
                    defaultHost = "manwa2.example",
                    searchScopes = listOf(SearchScope.ALL),
                ),
                searchHandler = { req ->
                    requests += req
                    FeedPage(items = listOf(sampleMediaItem(SiteId.MANWA2, "m_1", MediaKind.SERIAL_COMIC)), hasMore = false)
                },
            )

            val vm = SiteFeedViewModel(
                route = RavenRoute.SiteFeed(
                    siteId = SiteId.MANWA2.value,
                    query = "VAN JI",
                    scope = SearchScope.AUTHOR.name,
                    title = "VAN JI",
                ),
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                subscriptionRepository = harness.subscriptionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val loaded = expectMostRecentItem()
                assertEquals(SearchScope.ALL, requests.first().scope)
                assertEquals("VAN JI", loaded.title)
                assertFalse("unsupported author scope must not offer subscription", loaded.canSubscribe)
                cancelAndIgnoreRemainingEvents()
            }
        }
}
