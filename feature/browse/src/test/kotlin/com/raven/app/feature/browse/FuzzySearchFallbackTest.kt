package com.raven.app.feature.browse

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchQueryTerms
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Layer-1 fuzzy fallback: trigger predicate, per-mode budget, pagination lock and retry reset. */
@OptIn(ExperimentalCoroutinesApi::class)
class FuzzySearchFallbackTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val dictionary = TagDictionary(mapOf("tentacles" to "触手"))

    private fun descriptor() = SiteDescriptor(
        SiteId.NHENTAI,
        "Nhentai",
        primaryKind = MediaKind.COMIC,
        defaultHost = "nhentai.net",
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
    )

    private fun runner(registry: SiteRegistry) = SingleSiteSearchRunner(
        scope = kotlinx.coroutines.CoroutineScope(mainDispatcherRule.dispatcher),
        dispatchers = CustomAppDispatchers(mainDispatcherRule.dispatcher),
        siteRegistry = registry,
        currentGeneration = { 0L },
        tagDictionary = dictionary,
    )

    @Test
    fun `exact match keeps the submitted request and no hint`() = runTest(mainDispatcherRule.dispatcher) {
        val plugin = FakeSitePlugin(
            descriptor = descriptor(),
            searchHandler = { FeedPage(items = listOf(sampleMediaItem(SiteId.NHENTAI, "exact", MediaKind.COMIC))) },
            searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT),
        )
        val runner = runner(SiteRegistry(listOf(plugin)))
        runner.start(SiteId.NHENTAI, SearchQueryTerms("触手", emptyList()), SearchInputState(mode = SearchMode.SINGLE_SITE, query = "触手"), ComicLanguage.ALL, 0L)
        advanceUntilIdle()

        assertEquals(1, plugin.searchRequests.size)
        assertNull(runner.state.value.fallbackHint)
    }

    @Test
    fun `empty exact search retries the rewritten query once and reports the hint`() = runTest(mainDispatcherRule.dispatcher) {
        val plugin = FakeSitePlugin(
            descriptor = descriptor(),
            searchHandler = { request ->
                if (request.query == "tentacles") {
                    FeedPage(items = listOf(sampleMediaItem(SiteId.NHENTAI, "fuzzy", MediaKind.COMIC)))
                } else {
                    FeedPage(items = emptyList())
                }
            },
            searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT),
        )
        val runner = runner(SiteRegistry(listOf(plugin)))
        runner.start(SiteId.NHENTAI, SearchQueryTerms("触手", emptyList()), SearchInputState(mode = SearchMode.SINGLE_SITE, query = "触手"), ComicLanguage.ALL, 0L)
        advanceUntilIdle()

        val state = runner.state.value
        assertEquals(listOf("fuzzy"), state.rawItems.map { it.id })
        assertEquals("英文标签", state.fallbackHint)
        assertEquals(listOf("触手", "tentacles"), plugin.searchRequests.map { it.query })
    }

    @Test
    fun `disabled profile never issues a fallback request`() = runTest(mainDispatcherRule.dispatcher) {
        val plugin = FakeSitePlugin(
            descriptor = descriptor(),
            searchHandler = { FeedPage(items = emptyList()) },
        )
        val runner = runner(SiteRegistry(listOf(plugin)))
        runner.start(SiteId.NHENTAI, SearchQueryTerms("触手", emptyList()), SearchInputState(mode = SearchMode.SINGLE_SITE, query = "触手"), ComicLanguage.ALL, 0L)
        advanceUntilIdle()

        assertEquals(1, plugin.searchRequests.size)
        assertTrue(runner.state.value.rawItems.isEmpty())
        assertNull(runner.state.value.fallbackHint)
    }

    @Test
    fun `directory search scope never falls back`() = runTest(mainDispatcherRule.dispatcher) {
        val plugin = FakeSitePlugin(
            descriptor = descriptor(),
            searchHandler = { FeedPage(items = emptyList()) },
            isDirectorySearchFlag = true,
            searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT),
        )
        val runner = runner(SiteRegistry(listOf(plugin)))
        runner.start(SiteId.NHENTAI, SearchQueryTerms("触手", emptyList()), SearchInputState(mode = SearchMode.SINGLE_SITE, query = "触手"), ComicLanguage.ALL, 0L)
        advanceUntilIdle()

        assertEquals(1, plugin.searchRequests.size)
    }

    @Test
    fun `single site budget is capped at two rewritten attempts`() = runTest(mainDispatcherRule.dispatcher) {
        val attempts = mutableListOf<String?>()
        val plugin = FakeSitePlugin(
            descriptor = descriptor(),
            searchHandler = { request ->
                attempts += request.query
                FeedPage(items = emptyList())
            },
            searchQueryProfile = SearchQueryProfile(
                enabled = true,
                scriptHint = SearchScriptHint.ZH_HANT,
                strictAllTermsAnd = true,
            ),
        )
        val runner = runner(SiteRegistry(listOf(plugin)))
        runner.start(
            SiteId.NHENTAI,
            SearchQueryTerms("触手 [无修正] 巨乳", emptyList()),
            SearchInputState(mode = SearchMode.SINGLE_SITE, query = "触手 [无修正] 巨乳"),
            ComicLanguage.ALL,
            0L,
        )
        advanceUntilIdle()

        assertEquals(3, attempts.size)
        assertTrue(runner.state.value.rawItems.isEmpty())
    }

    @Test
    fun `cross site budget is one attempt and load more keeps the matched query`() = runTest(mainDispatcherRule.dispatcher) {
        val requests = mutableListOf<FeedRequest>()
        val plugin = FakeSitePlugin(
            descriptor = descriptor(),
            searchHandler = { request ->
                requests += request
                when {
                    request.query == "tentacles" && request.page == 1 ->
                        FeedPage(items = listOf(sampleMediaItem(SiteId.NHENTAI, "fuzzy", MediaKind.COMIC)), nextPage = 2, hasMore = true)
                    request.query == "tentacles" ->
                        FeedPage(items = listOf(sampleMediaItem(SiteId.NHENTAI, "fuzzy2", MediaKind.COMIC)))
                    else -> FeedPage(items = emptyList())
                }
            },
            searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT),
        )
        val cross = CrossSiteSearchRunner(
            scope = kotlinx.coroutines.CoroutineScope(mainDispatcherRule.dispatcher),
            dispatchers = CustomAppDispatchers(mainDispatcherRule.dispatcher),
            siteRegistry = SiteRegistry(listOf(plugin)),
            currentGeneration = { 0L },
            sessionStore = null,
            networkConnected = null,
            onFallback = {},
            tagDictionary = dictionary,
        )
        cross.start(
            selection = CrossSearchSelection(listOf(SiteId.NHENTAI)),
            input = SearchInputState(mode = SearchMode.CROSS_SITE, query = "触手"),
            siteLanguages = emptyMap(),
            generation = 0L,
        )
        advanceUntilIdle()

        val bucket = cross.state.value.bucketsBySite.getValue(SiteId.NHENTAI)
        assertEquals(listOf("fuzzy"), bucket.items.map { it.id })
        assertEquals("英文标签", bucket.fallbackHint)
        assertEquals("tentacles", bucket.effectiveQuery)
        assertEquals(listOf("触手", "tentacles"), requests.map { it.query })

        cross.loadMore(SiteId.NHENTAI)
        advanceUntilIdle()

        assertEquals("tentacles", requests.last().query)
        assertEquals(listOf("fuzzy", "fuzzy2"), cross.state.value.bucketsBySite.getValue(SiteId.NHENTAI).items.map { it.id })
    }

    @Test
    fun `retry resets the fallback lock and starts from the submitted query`() = runTest(mainDispatcherRule.dispatcher) {
        val requests = mutableListOf<FeedRequest>()
        var failFirst = true
        val plugin = FakeSitePlugin(
            descriptor = descriptor(),
            searchHandler = { request ->
                requests += request
                when {
                    request.query == "tentacles" && request.page == 1 ->
                        FeedPage(items = listOf(sampleMediaItem(SiteId.NHENTAI, "fuzzy", MediaKind.COMIC)))
                    request.query == "tentacles" -> throw IllegalStateException("boom")
                    failFirst -> FeedPage(items = emptyList())
                    else -> FeedPage(items = listOf(sampleMediaItem(SiteId.NHENTAI, "exact", MediaKind.COMIC)))
                }
            },
            searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT),
        )
        val cross = CrossSiteSearchRunner(
            scope = kotlinx.coroutines.CoroutineScope(mainDispatcherRule.dispatcher),
            dispatchers = CustomAppDispatchers(mainDispatcherRule.dispatcher),
            siteRegistry = SiteRegistry(listOf(plugin)),
            currentGeneration = { 0L },
            sessionStore = null,
            networkConnected = null,
            onFallback = {},
            tagDictionary = dictionary,
        )
        cross.start(
            selection = CrossSearchSelection(listOf(SiteId.NHENTAI)),
            input = SearchInputState(mode = SearchMode.CROSS_SITE, query = "触手"),
            siteLanguages = emptyMap(),
            generation = 0L,
        )
        advanceUntilIdle()
        assertEquals("tentacles", cross.state.value.bucketsBySite.getValue(SiteId.NHENTAI).effectiveQuery)

        failFirst = false
        cross.retry(SiteId.NHENTAI)
        advanceUntilIdle()

        val bucket = cross.state.value.bucketsBySite.getValue(SiteId.NHENTAI)
        assertEquals("触手", requests.last().query)
        assertNull(bucket.effectiveQuery)
        assertEquals(listOf("exact"), bucket.items.map { it.id })
    }

    @Test
    fun `date filtered search never triggers the fuzzy fallback`() = runTest(mainDispatcherRule.dispatcher) {
        val plugin = FakeSitePlugin(
            descriptor = descriptor(),
            searchHandler = { FeedPage(items = emptyList()) },
            searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT),
        )
        val runner = runner(SiteRegistry(listOf(plugin)))
        runner.start(
            SiteId.NHENTAI,
            SearchQueryTerms("触手", emptyList()),
            SearchInputState(
                mode = SearchMode.SINGLE_SITE,
                query = "触手",
                advancedFilters = AdvancedSearchFilters(publishedFrom = "2026-01-01"),
            ),
            ComicLanguage.ALL,
            0L,
        )
        advanceUntilIdle()

        assertEquals(1, plugin.searchRequests.size)
        assertNull(runner.state.value.fallbackHint)
    }

    @Test
    fun `cross site fallback keeps the shared concurrency budget`() = runTest(mainDispatcherRule.dispatcher) {
        val plugin = FakeSitePlugin(
            descriptor = descriptor(),
            searchHandler = { request ->
                if (request.query == "tentacles") {
                    FeedPage(items = listOf(sampleMediaItem(SiteId.NHENTAI, "fuzzy", MediaKind.COMIC)))
                } else {
                    FeedPage(items = emptyList())
                }
            },
            searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT),
        )
        val cross = CrossSiteSearchRunner(
            scope = kotlinx.coroutines.CoroutineScope(mainDispatcherRule.dispatcher),
            dispatchers = CustomAppDispatchers(mainDispatcherRule.dispatcher),
            siteRegistry = SiteRegistry(listOf(plugin)),
            currentGeneration = { 0L },
            sessionStore = null,
            networkConnected = null,
            onFallback = {},
            tagDictionary = dictionary,
        )
        cross.start(
            selection = CrossSearchSelection(listOf(SiteId.NHENTAI)),
            input = SearchInputState(mode = SearchMode.CROSS_SITE, query = "触手"),
            siteLanguages = emptyMap(),
            generation = 0L,
        )
        advanceUntilIdle()

        val bucket = cross.state.value.bucketsBySite.getValue(SiteId.NHENTAI)
        assertEquals(listOf("fuzzy"), bucket.items.map { it.id })
        assertEquals(2, plugin.searchRequests.size)
    }

}
