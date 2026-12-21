package com.raven.app.feature.browse

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.common.SearchQueryTerms
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WaveBBatch1BFixesTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `weighted tag rank keeps observed spelling and does not import hidden site caches`() {
        val site = SiteId.IWARA
        val top = sampleMediaItem(site, "a").copy(tags = listOf(TagRef(" Alpha ", "First"), TagRef(" ")))
        val next = sampleMediaItem(site, "b").copy(tags = listOf(TagRef("\ue001"), TagRef("🦉")))
        val works = listOf(top, next)
        val cache = mapOf(top.compositeKey to listOf(TagRef("alpha", "Later", "artist")))
        val siteCache = cache.values.toList()
        val fallback = listOf(TagSuggestion("ALPHA", "ignored"), TagSuggestion("built-in", "localized"))
        val expected = listOf(
            RankedTag("Alpha", "First", "artist", 6),
            RankedTag("🦉", "🦉", "", 1),
            RankedTag("\ue001", "\ue001", "", 1),
            RankedTag("built-in", "localized", "", SearchViewModel.MAX_TRENDING_TAGS - 1),
        )
        assertEquals(expected, rankTrendingTags(works, cache, siteCache, fallback))
        if (RustParsers.available) assertEquals(expected, nativeTrendingTags(works, cache, siteCache, fallback))
        val foreign = sampleMediaItem(SiteId.R34V, "a").compositeKey
        val visible = buildTrendingTags(
            site, works, cache + (foreign to listOf(TagRef("hidden"))),
            translateTags = false, tagDictionary = com.raven.app.core.common.TagDictionary(emptyMap()),
        )
        assertEquals(listOf("Alpha", "🦉", "\ue001"), visible.map { it.slug })
        assertEquals(listOf(6, 1, 1), visible.map { it.count })
    }

    @Test
    fun `setMode to cross site drops single-site scope filters language and incompatible sort`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val site = comicSite(SiteId.NHENTAI)
            harness.preferencesRepository.sites.setActiveSiteId(site.id)
            harness.preferencesRepository.sites.setSiteLanguage(site.id, ComicLanguage.CHINESE)
            val vm = harness.searchViewModel(listOf(site))
            observeUi(vm)
            vm.updateQuery("solo")
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals(1, site.searchRequests.size)

            vm.selectScope(SearchScope.TAG)
            vm.applyAdvancedFilters(
                AdvancedSearchFilters(
                    includeTags = listOf("tag-a"), category = "doujin", year = 2022, month = 4, minPages = 5,
                    publishedFrom = "2024-01-01",
                ),
                ComicLanguage.JAPANESE,
                autoSubmit = false,
            )
            vm.selectSort(FeedSort.POPULAR)
            advanceUntilIdle()
            assertEquals(SearchScope.TAG, vm.uiState.value.scope)
            assertEquals(ComicLanguage.JAPANESE, vm.uiState.value.comicLanguage)

            vm.setMode(SearchMode.CROSS_SITE)
            advanceUntilIdle()

            val cross = vm.uiState.value
            assertEquals(SearchScope.ALL, cross.scope)
            assertTrue(cross.advancedFilters.includeTags.isEmpty())
            assertNull(cross.advancedFilters.category)
            assertNull(cross.advancedFilters.year)
            assertNull(cross.advancedFilters.month)
            assertNull(cross.advancedFilters.minPages)
            // The client-side date range survives because cross-site runs still apply it locally.
            assertEquals("2024-01-01", cross.advancedFilters.publishedFrom)
            // The explicit Japanese override is dropped; the site default takes over again.
            assertEquals(ComicLanguage.CHINESE, cross.comicLanguage)
            // POPULAR is shared by cross-site runs, so the compatible sort is preserved.
            assertEquals(FeedSort.POPULAR, cross.sort)
            // VIEWS_TODAY only exists for single-site runs and degenerates to RELEVANCE.
            assertEquals(FeedSort.RELEVANCE, FeedSort.VIEWS_TODAY.crossSiteCompatibleSort())
            assertEquals(FeedSort.POPULAR, FeedSort.POPULAR.crossSiteCompatibleSort())
        }

    @Test
    fun `scope sort and date range only resubmit an executed single-site search`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val site = comicSite(SiteId.NHENTAI)
            harness.preferencesRepository.sites.setActiveSiteId(site.id)
            val vm = harness.searchViewModel(listOf(site))
            observeUi(vm)

            vm.selectScope(SearchScope.TAG)
            vm.selectSort(FeedSort.POPULAR)
            vm.setDateRange("2024-01-01", "2024-02-01")
            advanceUntilIdle()
            assertTrue(site.searchRequests.isEmpty())
            assertEquals("2024-01-01", vm.uiState.value.advancedFilters.publishedFrom)

            vm.updateQuery("solo")
            vm.submitSearch()
            advanceUntilIdle()
            assertEquals(1, site.searchRequests.size)

            vm.selectScope(SearchScope.AUTHOR)
            advanceUntilIdle()
            assertEquals(SearchScope.AUTHOR, site.searchRequests.last().scope)

            vm.selectSort(FeedSort.NEWEST)
            advanceUntilIdle()
            assertEquals(FeedSort.NEWEST, site.searchRequests.last().sort)

            vm.setDateRange("2024-03-01", "2024-04-01")
            advanceUntilIdle()
            assertEquals("2024-03-01", site.searchRequests.last().advancedFilters.publishedFrom)
            val executed = site.searchRequests.size

            vm.setDateRange("2024-03-01", "2024-04-01")
            advanceUntilIdle()
            assertEquals(executed, site.searchRequests.size)
        }

    @Test
    fun `saved search replays only the filters the target site declares`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val target = comicSite(SiteId.NHENTAI, supportedFilters = setOf(AdvancedFilterField.LANGUAGE))
            val vm = harness.searchViewModel(listOf(target))
            val recipe = SavedSearch(
                id = "filters", name = "Year plus range", siteIds = listOf(target.id), scope = SearchScope.TAG,
                filters = AdvancedSearchFilters(year = 2024, publishedFrom = "2024-01-01"),
            )

            vm.applySavedSearch(recipe)
            advanceUntilIdle()

            val request = target.searchRequests.single()
            assertNull(request.advancedFilters.year)
            assertEquals("2024-01-01", request.advancedFilters.publishedFrom)
        }

    @Test
    fun `buildSearchRequest strips unsupported year while keeping the date range`() {
        val plugin = comicSite(SiteId.NHENTAI, supportedFilters = setOf(AdvancedFilterField.LANGUAGE))
        val source = requireNotNull(plugin.searchSource)

        val request = buildSearchRequest(
            plugin,
            source,
            SearchQueryTerms(query = "solo", excludeTags = emptyList()),
            SearchInputState(
                query = "solo",
                advancedFilters = AdvancedSearchFilters(year = 2024, publishedFrom = "2024-01-01"),
            ),
            ComicLanguage.ALL,
        )

        assertNull(request.advancedFilters.year)
        assertEquals("2024-01-01", request.advancedFilters.publishedFrom)
    }

    @Test
    fun `suggestion tokens quote multi-word exclusions and keep typed namespaces`() {
        assertEquals("\"big breasts\"", applySuggestionToken("", "big breasts"))
        assertEquals("-\"big breasts\"", applySuggestionToken("-", "big breasts"))
        assertEquals("female:\"big breasts\"", applySuggestionToken("female:", "big breasts"))
        assertEquals("solo female:\"big breasts\"", applySuggestionToken("solo female:", "big breasts"))
        assertEquals("solo -female:\"big breasts\"", applySuggestionToken("solo -female:", "big breasts"))
        assertEquals("blonde", applySuggestionToken("", "blonde"))
        assertEquals("solo blonde", applySuggestionToken("solo ", "blonde"))
    }

    @Test
    fun `single-site runner progresses past a plugin-filtered empty page`() =
        runTest(mainDispatcherRule.dispatcher) {
            val siteId = SiteId.NHENTAI
            val plugin = FakeSitePlugin(
                descriptor = comicDescriptor(siteId),
                searchHandler = { request ->
                    when (request.page) {
                        1 -> FeedPage(
                            items = listOf(sampleMediaItem(siteId, "first", MediaKind.COMIC)),
                            nextPage = 2,
                            hasMore = true,
                        )
                        2 -> FeedPage(items = emptyList(), nextPage = 3, hasMore = true)
                        else -> FeedPage(
                            items = listOf(sampleMediaItem(siteId, "second", MediaKind.COMIC)),
                            nextPage = null,
                            hasMore = false,
                        )
                    }
                },
            )
            val runner = SingleSiteSearchRunner(
                scope = this,
                dispatchers = CustomAppDispatchers(mainDispatcherRule.dispatcher),
                siteRegistry = SiteRegistry(listOf(plugin)),
                currentGeneration = { 0L },
            )

            runner.start(
                targetSiteId = siteId,
                terms = SearchQueryTerms(query = "tag", excludeTags = emptyList()),
                inputSnapshot = SearchInputState(mode = SearchMode.SINGLE_SITE, query = "tag", scope = SearchScope.TAG),
                siteLanguage = ComicLanguage.ALL,
                generation = 0L,
            )
            advanceUntilIdle()

            runner.loadNextPage()
            advanceUntilIdle()

            val state = runner.state.value
            assertEquals(listOf("first", "second"), state.rawItems.map { it.id })
            assertEquals(3, state.currentPage)
            assertFalse(state.hasMore)
        }

    @Test
    fun `cross-site load more keeps hasMore after a plugin-filtered empty page`() =
        runTest(mainDispatcherRule.dispatcher) {
            val siteId = SiteId.NHENTAI
            val plugin = FakeSitePlugin(
                descriptor = comicDescriptor(siteId),
                searchHandler = { request ->
                    when (request.page) {
                        1 -> FeedPage(
                            items = listOf(sampleMediaItem(siteId, "first", MediaKind.COMIC)),
                            nextPage = 2,
                            hasMore = true,
                        )
                        else -> FeedPage(items = emptyList(), nextPage = 3, hasMore = true)
                    }
                },
            )
            val runner = CrossSiteSearchRunner(
                scope = this,
                dispatchers = CustomAppDispatchers(mainDispatcherRule.dispatcher),
                siteRegistry = SiteRegistry(listOf(plugin)),
                currentGeneration = { 0L },
                sessionStore = null,
                networkConnected = null,
                onFallback = {},
            )

            runner.start(
                selection = CrossSearchSelection(listOf(siteId)),
                input = SearchInputState(mode = SearchMode.CROSS_SITE, query = "tag", scope = SearchScope.TAG),
                siteLanguages = emptyMap(),
                generation = 0L,
            )
            advanceUntilIdle()
            assertTrue(runner.state.value.bucketsBySite.getValue(siteId).hasMore)

            runner.loadMore(siteId)
            advanceUntilIdle()

            val bucket = runner.state.value.bucketsBySite.getValue(siteId)
            assertEquals(listOf("first"), bucket.items.map { it.id })
            assertEquals(2, bucket.currentPage)
            assertEquals(3, bucket.nextPage)
            assertTrue(bucket.hasMore)
        }

    @Test
    fun `cross-site load more keeps EMPTY status when merged items remain empty`() =
        runTest(mainDispatcherRule.dispatcher) {
            val siteId = SiteId.NHENTAI
            val plugin = FakeSitePlugin(
                descriptor = comicDescriptor(siteId),
                searchHandler = { request ->
                    FeedPage(items = emptyList(), nextPage = request.page + 1, hasMore = true)
                },
            )
            val runner = CrossSiteSearchRunner(
                scope = this,
                dispatchers = CustomAppDispatchers(mainDispatcherRule.dispatcher),
                siteRegistry = SiteRegistry(listOf(plugin)),
                currentGeneration = { 0L },
                sessionStore = null,
                networkConnected = null,
                onFallback = {},
            )

            runner.start(
                selection = CrossSearchSelection(listOf(siteId)),
                input = SearchInputState(mode = SearchMode.CROSS_SITE, query = "missing"),
                siteLanguages = emptyMap(),
                generation = 0L,
            )
            advanceUntilIdle()
            val afterStart = runner.state.value.bucketsBySite.getValue(siteId)
            assertEquals(CrossSiteStatus.EMPTY, afterStart.status)
            assertEquals(1, afterStart.currentPage)
            assertEquals(2, afterStart.nextPage)
            assertTrue(afterStart.hasMore)

            runner.loadMore(siteId)
            advanceUntilIdle()

            val bucket = runner.state.value.bucketsBySite.getValue(siteId)
            assertEquals(CrossSiteStatus.EMPTY, bucket.status)
            assertTrue(bucket.items.isEmpty())
            assertEquals(2, bucket.currentPage)
            assertEquals(3, bucket.nextPage)
            assertTrue(bucket.hasMore)
        }

    @Test
    fun `cross-site first page leaves plugin-filtered empty page loadable without auto-fetching page 2`() =
        runTest(mainDispatcherRule.dispatcher) {
            val siteId = SiteId.NHENTAI
            val plugin = FakeSitePlugin(
                descriptor = comicDescriptor(siteId),
                searchHandler = { request ->
                    when (request.page) {
                        1 -> FeedPage(items = emptyList(), nextPage = 2, hasMore = true)
                        else -> FeedPage(
                            items = listOf(sampleMediaItem(siteId, "p2", MediaKind.COMIC)),
                            hasMore = false,
                        )
                    }
                },
            )
            val runner = CrossSiteSearchRunner(
                scope = this,
                dispatchers = CustomAppDispatchers(mainDispatcherRule.dispatcher),
                siteRegistry = SiteRegistry(listOf(plugin)),
                currentGeneration = { 0L },
                sessionStore = null,
                networkConnected = null,
                onFallback = {},
            )

            runner.start(
                selection = CrossSearchSelection(listOf(siteId)),
                input = SearchInputState(mode = SearchMode.CROSS_SITE, query = "tag"),
                siteLanguages = emptyMap(),
                generation = 0L,
            )
            advanceUntilIdle()

            val afterStart = runner.state.value.bucketsBySite.getValue(siteId)
            assertEquals(CrossSiteStatus.EMPTY, afterStart.status)
            assertEquals(1, afterStart.currentPage)
            assertTrue(afterStart.hasMore)
            assertEquals(1, plugin.searchRequests.size)

            runner.loadMore(siteId)
            advanceUntilIdle()

            val state = runner.state.value
            val bucket = state.bucketsBySite.getValue(siteId)
            assertEquals(CrossSiteStatus.SUCCESS, bucket.status)
            assertEquals(listOf("p2"), bucket.items.map { it.id })
            assertEquals(2, bucket.currentPage)
            assertTrue(bucket.items.single().browseKey in state.resultOrder)
        }

    @Test
    fun `cross-site first page auto-skips date-filtered empty page`() =
        runTest(mainDispatcherRule.dispatcher) {
            val siteId = SiteId.NHENTAI
            val plugin = FakeSitePlugin(
                descriptor = comicDescriptor(siteId),
                searchHandler = { request ->
                    when (request.page) {
                        1 -> FeedPage(
                            items = listOf(sampleMediaItem(siteId, "old", MediaKind.COMIC, dateLabel = "2020-01-01")),
                            nextPage = 2,
                            hasMore = true,
                        )
                        else -> FeedPage(
                            items = listOf(sampleMediaItem(siteId, "recent", MediaKind.COMIC, dateLabel = "2024-06-01")),
                            hasMore = false,
                        )
                    }
                },
            )
            val runner = CrossSiteSearchRunner(
                scope = this,
                dispatchers = CustomAppDispatchers(mainDispatcherRule.dispatcher),
                siteRegistry = SiteRegistry(listOf(plugin)),
                currentGeneration = { 0L },
                sessionStore = null,
                networkConnected = null,
                onFallback = {},
            )

            runner.start(
                selection = CrossSearchSelection(listOf(siteId)),
                input = SearchInputState(
                    mode = SearchMode.CROSS_SITE,
                    query = "tag",
                    advancedFilters = AdvancedSearchFilters(publishedFrom = "2024-01-01"),
                ),
                siteLanguages = emptyMap(),
                generation = 0L,
            )
            advanceUntilIdle()

            val state = runner.state.value
            val bucket = state.bucketsBySite.getValue(siteId)
            assertEquals(CrossSiteStatus.SUCCESS, bucket.status)
            assertEquals(2, bucket.currentPage)
            assertEquals(listOf("old", "recent"), bucket.items.map { it.id })
            assertTrue(bucket.items.map { it.browseKey }.all { it in state.resultOrder })
        }

    @Test
    fun `trending tags backfill English dictionary tags only on EH family sites`() {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val nonEhSite = SiteId.NHENTAI
        val nonEhWorks = listOf(
            sampleMediaItem(
                nonEhSite,
                "1",
                MediaKind.COMIC,
                tags = listOf(TagRef(slug = "chinese-only", label = "中文标签")),
            ),
        )

        val nonEnglish = buildTrendingTags(
            siteId = nonEhSite,
            works = nonEhWorks,
            cachedTagsByKey = emptyMap(),
            translateTags = false,
            tagDictionary = harness.runtimeDictionary,
            defaultLanguage = ComicLanguage.CHINESE,
        )
        assertEquals(listOf("chinese-only"), nonEnglish.map { it.slug })

        val neutralNonEh = buildTrendingTags(
            siteId = nonEhSite,
            works = nonEhWorks,
            cachedTagsByKey = emptyMap(),
            translateTags = false,
            tagDictionary = harness.runtimeDictionary,
            defaultLanguage = ComicLanguage.ALL,
        )
        assertEquals(listOf("chinese-only"), neutralNonEh.map { it.slug })

        val markerWorks = listOf(
            sampleMediaItem(
                nonEhSite,
                "2",
                MediaKind.COMIC,
                tags = listOf(TagRef(slug = "# 內射", label = "# 內射")),
            ),
        )
        val markerTrending = buildTrendingTags(
            siteId = nonEhSite,
            works = markerWorks,
            cachedTagsByKey = emptyMap(),
            translateTags = true,
            tagDictionary = harness.runtimeDictionary,
            defaultLanguage = ComicLanguage.ALL,
        )
        assertEquals("# 內射", markerTrending.single().slug)
        assertEquals("内射", markerTrending.single().localizedName)

        val authorRequests = SiteFeedRequests(
            route = RavenRoute.SiteFeed(siteId = nonEhSite.value, scope = SearchScope.AUTHOR.name, title = "tentacles"),
            plugin = null,
            siteId = nonEhSite,
            scope = SearchScope.AUTHOR,
            querySlug = "tentacles",
            tagDictionary = harness.runtimeDictionary,
        )
        assertEquals(
            "tentacles",
            authorRequests.displayTitle(
                explicitTitle = "tentacles",
                serverTitle = null,
                sectionTitle = null,
                translateTags = true,
                siteName = nonEhSite.value,
            ),
        )
        val tagRequests = SiteFeedRequests(
            route = RavenRoute.SiteFeed(siteId = nonEhSite.value, scope = SearchScope.TAG.name, title = "tentacles"),
            plugin = null,
            siteId = nonEhSite,
            scope = SearchScope.TAG,
            querySlug = "tentacles",
            tagDictionary = harness.runtimeDictionary,
        )
        assertEquals(
            "触手",
            tagRequests.displayTitle(
                explicitTitle = "tentacles",
                serverTitle = null,
                sectionTitle = null,
                translateTags = true,
                siteName = nonEhSite.value,
            ),
        )

        for (ehSite in listOf(SiteId.EHENTAI, SiteId.EXHENTAI)) {
            val ehWorks = listOf(
                sampleMediaItem(
                    ehSite,
                    "1",
                    MediaKind.COMIC,
                    tags = listOf(TagRef(slug = "eh-native", label = "EH Native")),
                ),
            )
            val ehNeutral = buildTrendingTags(
                siteId = ehSite,
                works = ehWorks,
                cachedTagsByKey = emptyMap(),
                translateTags = false,
                tagDictionary = harness.runtimeDictionary,
                defaultLanguage = ComicLanguage.ALL,
            )
            assertTrue(ehNeutral.size > 1)
            assertEquals("eh-native", ehNeutral.first().slug)

            val ehChinese = buildTrendingTags(
                siteId = ehSite,
                works = ehWorks,
                cachedTagsByKey = emptyMap(),
                translateTags = false,
                tagDictionary = harness.runtimeDictionary,
                defaultLanguage = ComicLanguage.CHINESE,
            )
            assertEquals(listOf("eh-native"), ehChinese.map { it.slug })
        }
    }

    @Test
    fun `truncated catalogs and HTTP 5xx stay recoverable without a connection issue`() {
        val truncated = SiteException.TruncatedCatalog("catalog incomplete").toBrowseFailure()
        assertEquals("站点内容目录不完整，部分内容可能未加载", truncated.message)
        assertFalse(truncated.connectionIssue)
        assertFalse(truncated.authRequired)

        val http = SiteException.Network("HTTP 503 for https://nhentai.example/search").toBrowseFailure(
            deviceConnected = false,
        )
        assertEquals("站点响应异常（HTTP 503），请稍后重试", http.message)
        assertFalse(http.connectionIssue)
        assertFalse(http.authRequired)
    }

    /** Keeps [SearchViewModel.uiState] subscribed so `stateIn(WhileSubscribed)` computes values. */
    private fun TestScope.observeUi(vm: SearchViewModel) {
        backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()
    }

    private fun comicDescriptor(siteId: SiteId) = SiteDescriptor(
        siteId,
        siteId.value,
        primaryKind = MediaKind.COMIC,
        defaultHost = "${siteId.value}.example",
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
        supportedFilters = setOf(AdvancedFilterField.LANGUAGE, AdvancedFilterField.YEAR),
    )

    private fun comicSite(
        siteId: SiteId,
        supportedFilters: Set<AdvancedFilterField> = setOf(AdvancedFilterField.LANGUAGE, AdvancedFilterField.YEAR),
    ) = FakeSitePlugin(
        descriptor = comicDescriptor(siteId).copy(supportedFilters = supportedFilters),
        supportedSearchSortsProvider = { listOf(FeedSort.NEWEST, FeedSort.POPULAR) },
        searchHandler = { FeedPage(emptyList()) },
    )
}
