package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.UpdateInboxItem
import app.cash.turbine.test
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseRefinementTest {
    @get:Rule val mainRule = MainDispatcherRule()

    private fun fixture(vararg choices: SiteSectionSpec): Pair<SiteFeedViewModel, FakeSitePlugin> {
        val harness = BrowseTestHarness(mainRule.dispatcher)
        val id = SiteId.of("filters")
        val base = listOf(SiteSectionSpec("home", "首页"), SiteSectionSpec("latest", "最新"))
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(id, "频道", primaryKind = MediaKind.VIDEO, defaultHost = "test.invalid",
                sections = base + choices),
            feedHandler = { req ->
                FeedPage(items = listOf(sampleMediaItem(id, "item-${req.page}")), hasMore = req.page == 1, nextPage = 2)
            },
        )
        val first = choices.first()
        val route = RavenRoute.SiteFeed(
            siteId = id.value, section = first.id, category = first.category.takeIf(String::isNotBlank),
            title = first.title, sort = first.defaultSort.name,
        )
        return SiteFeedViewModel(
            route, SiteRegistry(listOf(plugin)), harness.preferencesRepository, harness.historyRepository,
            harness.shelfRepository, harness.subscriptionRepository, harness.dispatchers,
        ) to plugin
    }

    @Test
    fun independentTypeAndOrderSurvivePaginationAndCanBeClearedSeparately() = runTest(mainRule.dispatcher) {
        val (vm, site) = fixture(SiteSectionSpec("chinese", "字幕", defaultSort = FeedSort.DEFAULT, groupTitle = "类型"))
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectSort(FeedSort.NEWEST)
            advanceUntilIdle()
            vm.loadNextPage()
            advanceUntilIdle()
            vm.selectSection("chinese")
            advanceUntilIdle()
            vm.selectSort(FeedSort.DEFAULT)
            advanceUntilIdle()
            assertEquals(listOf("chinese", "chinese", "chinese", "latest", "home"), site.feedRequests.map { it.section })
            assertEquals(listOf(1, 1, 2, 1, 1), site.feedRequests.map { it.page })
            assertEquals(List(3) { FeedSort.NEWEST }, site.feedRequests.drop(1).take(3).map { it.sort })
            assertEquals("首页", expectMostRecentItem().title)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun exclusiveCategoryReplacesOldValueThroughRefreshAndClear() = runTest(mainRule.dispatcher) {
        val (vm, site) = fixture(
            SiteSectionSpec("city_1", "日本", category = "city_1", groupTitle = "地区"),
            SiteSectionSpec("end_1", "完结", category = "end_1", groupTitle = "连载状态"),
        )
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectSection("end_1")
            advanceUntilIdle()
            vm.loadNextPage()
            advanceUntilIdle()
            vm.refresh()
            advanceUntilIdle()
            vm.selectSection("end_1")
            advanceUntilIdle()
            assertEquals(listOf("city_1", "end_1", "end_1", "end_1", null), site.feedRequests.map { it.category })
            assertEquals("最新", expectMostRecentItem().title)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun themesStayWithRegionFiltersWhenASeparateRankingListExists() = runTest(mainRule.dispatcher) {
        val (vm, site) = fixture(
            SiteSectionSpec("cid_1", "冒险", category = "cid_1", groupTitle = "题材"),
            SiteSectionSpec("city_2", "日本", category = "city_2", groupTitle = "地区"),
            SiteSectionSpec("rank_all", "人气总榜", groupTitle = "排行榜"),
        )
        vm.uiState.test {
            advanceUntilIdle()
            vm.selectSection("city_2")
            advanceUntilIdle()
            assertEquals("日本", expectMostRecentItem().title)
            assertEquals(listOf("cid_1", "city_2"), site.feedRequests.map { it.category })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun rankingTabsPreserveTheThemeWithoutSendingAnUnsupportedCombination() = runTest(mainRule.dispatcher) {
        val (vm, site) = fixture(
            SiteSectionSpec("theme_a", "冒险", category = "theme_a", groupTitle = "题材"),
            SiteSectionSpec("rank_day", "日榜 · 男频", groupTitle = "排行榜"),
            SiteSectionSpec("rank_week", "周榜 · 男频", groupTitle = "排行榜"),
        )
        vm.uiState.test {
            advanceUntilIdle()
            vm.loadNextPage()
            advanceUntilIdle()
            vm.selectSection("rank_day")
            advanceUntilIdle()
            vm.selectSection("rank_week")
            advanceUntilIdle()
            assertEquals("周榜 · 男频", expectMostRecentItem().title)
            vm.selectSection("theme_a")
            advanceUntilIdle()
            val restored = expectMostRecentItem()
            assertEquals(2, restored.currentPage)
            assertEquals("冒险", restored.title)
            assertEquals(listOf("theme_a", "theme_a", null, null), site.feedRequests.map { it.category })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun eachArchiveTabRetainsItsOwnSecondPageAndHeading() = runTest(mainRule.dispatcher) {
        val (vm, site) = fixture(
            SiteSectionSpec("latest-updates", "最新更新", groupTitle = "分区"),
            SiteSectionSpec("most-popular", "热门", groupTitle = "分区"),
            SiteSectionSpec("top-rated", "高分", groupTitle = "分区"),
        )
        vm.uiState.test {
            advanceUntilIdle()
            vm.loadNextPage()
            advanceUntilIdle()
            vm.selectSection("top-rated")
            advanceUntilIdle()
            assertEquals("高分", expectMostRecentItem().title)
            vm.selectSection("latest-updates")
            advanceUntilIdle()
            val restored = expectMostRecentItem()
            assertEquals("最新更新", restored.title)
            assertEquals(2, restored.items.size)
            assertEquals(listOf("latest-updates", "latest-updates", "top-rated"), site.feedRequests.map { it.section })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun noCompletedShelfItemOrClearedFollowBecomesAnUnreadUpdate() {
        val site = SiteId.MANGACOPY
        val work = SeriesFollow(site, "series", "本地追更", "series")
        val chapter = sampleMediaItem(site, "series:2", MediaKind.SERIAL_COMIC)
        val fresh = UpdateInboxItem("item", InboxSourceKind.SERIES_FOLLOW, "${site.value}:series", "追更", chapter, 4)
        val stale = listOf(
            fresh.copy(sourceId = "${site.value}:unfollowed"),
            fresh.copy(sourceKind = InboxSourceKind.SAVED_SEARCH),
            fresh.copy(isRead = true),
            fresh.copy(item = chapter.copy(siteId = SiteId.RELAMANHUA)),
        )
        if (RustParsers.available) {
            val next = fresh.copy(item = chapter.copy(id = "series:3"), discoveredAt = 5)
            val newer = fresh.copy(item = chapter.copy(title = "Revised"), discoveredAt = 6)
            val native = nativeUnreadChapters(listOf(work), stale + fresh + next + newer)
            assertEquals(listOf(newer.item, next.item), native)
        }
        assertEquals(emptyList<Any>(), unreadFollowChapters(listOf(work), stale))
        assertEquals(listOf(chapter), unreadFollowChapters(listOf(work), stale + fresh + fresh.copy(id = "duplicate")))
    }

    @Test
    fun loadedFiltersDeduplicatePerRowAndMatchMultipleFieldsWithoutIndexingPrivateExtras() {
        val first = sampleMediaItem(SiteId.IWARA, "42").copy(
            title = "Yellow", author = AuthorRef("artist", "Creator"), durationSeconds = 99,
            tags = listOf(TagRef("sea", "海"), TagRef("sea", "海"), TagRef("single"), TagRef("single")),
            extra = mapOf("summary" to "深蓝", "filter.系列" to "Atlas", "internal" to "excluded"),
        )
        val items = listOf(
            first, first.copy(id = "142", tags = listOf(TagRef("sea", "海"))),
            first.copy(id = "43", author = null, tags = emptyList(), durationSeconds = 1800, extra = emptyMap()),
        )
        val index = LoadedFeedIndex(items)
        assertEquals(listOf("海"), index.choices["常见标签"])
        assertEquals(listOf("Creator"), index.choices["创作者"])
        assertEquals(listOf("不足 5 分钟", "20–59 分钟"), index.choices["时长"])
        val fields = mapOf("常见标签" to "海", "创作者" to "Creator", "系列" to "Atlas")
        val words = listOf("42", "YELLOW", "creator", "海", "SEa", "深蓝", "atlas")
        assertEquals(listOf(first), index.filter(LoadedSelection(words.joinToString(" "), fields)))
        assertEquals(items.take(2), index.filter(LoadedSelection(fields = fields)))
        assertEquals(emptyList<Any>(), index.filter(LoadedSelection("excluded")))
        if (RustParsers.available) {
            assertEquals(index.choices, index.nativeChoices())
            assertEquals(listOf(first), index.nativeFilter(fields, words))
            assertEquals(items.take(2), index.nativeFilter(fields, emptyList()))
            assertEquals(emptyMap<String, List<String>>(), LoadedFeedIndex(emptyList()).nativeChoices())
        }
        val emptyNamed = first.copy(id = "empty-name", author = AuthorRef("blank", ""))
        val absentAuthor = first.copy(id = "no-author", author = null)
        val authorIndex = LoadedFeedIndex(listOf(absentAuthor, emptyNamed))
        assertEquals(
            listOf(emptyNamed),
            authorIndex.filter(LoadedSelection(fields = mapOf("创作者" to ""))),
        )
    }

    @Test
    fun publicSearchHintsFollowScopeAndPageBounds() {
        val directory = SearchUiState(searchesPeople = true)
        assertEquals("查 Coser 名录", directory.queryHint)
        assertEquals("查作者作品", directory.copy(scope = SearchScope.AUTHOR).queryHint)
        assertEquals("查角色作品", directory.copy(scope = SearchScope.CHARACTER).queryHint)
        assertNull(SearchUiState().queryHint)
        assertEquals("日语 · 10–30 页", AdvancedSearchFilters(minPages = 10, maxPages = 30).pageSummary(ComicLanguage.JAPANESE))
        assertEquals("至多 10 页", AdvancedSearchFilters(maxPages = 10).pageSummary(ComicLanguage.ALL))
        assertNull(AdvancedSearchFilters().pageSummary(ComicLanguage.ALL))
    }
}
