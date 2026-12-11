package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelDiscoveryTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `discovery ranks popular works and tags from the site feed`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val r34Plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(SiteId.R34V, "Rule34Video", primaryKind = MediaKind.VIDEO, defaultHost = "r34.example"),
                feedHandler = {
                    FeedPage(
                        items = listOf(
                            sampleMediaItem(SiteId.R34V, "hot-1", MediaKind.VIDEO).copy(
                                tags = listOf(TagRef(slug = "cosplay"), TagRef(slug = "maid")),
                            ),
                            sampleMediaItem(SiteId.R34V, "hot-2", MediaKind.VIDEO).copy(
                                tags = listOf(TagRef(slug = "cosplay"), TagRef(slug = "stockings")),
                            ),
                            sampleMediaItem(SiteId.R34V, "hot-3", MediaKind.VIDEO).copy(
                                tags = listOf(TagRef(slug = "maid")),
                            ),
                        ),
                    )
                },
            )
            val vm = SearchViewModel(
                dependencies = SearchViewModelDependencies(
                    siteRegistry = SiteRegistry(listOf(r34Plugin)),
                    preferencesRepository = harness.preferencesRepository,
                    searchHistoryRepository = harness.searchHistoryRepository,
                    subscriptionRepository = harness.subscriptionRepository,
                    historyRepository = harness.historyRepository,
                    shelfRepository = harness.shelfRepository,
                    dispatchers = harness.dispatchers,
                ),
            )

            vm.uiState.test {
                advanceUntilIdle()
                val state = expectMostRecentItem()
                assertTrue(state.trendingTags.isNotEmpty())
                assertTrue(state.hotTagRanking.isNotEmpty())
                assertEquals("cosplay", state.hotTagRanking.first().slug)
                assertEquals(listOf("hot-1", "hot-2", "hot-3"), state.hotWorksRanking.map { it.id })
                assertTrue(r34Plugin.feedRequests.single().advancedFilters.excludeTags.isEmpty())
                cancelAndIgnoreRemainingEvents()
            }
        }
    @Test
    fun `cross-site source selection supports category toggles and explicit site subsets`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            fun plugin(id: SiteId, kind: MediaKind, host: String) = FakeSitePlugin(
                descriptor = SiteDescriptor(id, id.value, primaryKind = kind, defaultHost = host),
                searchHandler = { FeedPage(items = emptyList()) },
            )
            val video = plugin(SiteId.R34V, MediaKind.VIDEO, "v.example")
            val comic = plugin(SiteId.NHENTAI, MediaKind.COMIC, "c.example")
            val comic2 = plugin(SiteId.JMCOMIC, MediaKind.COMIC, "c2.example")
            val serial = plugin(SiteId.GUAZIMANHUA, MediaKind.SERIAL_COMIC, "s.example")
            val photo = plugin(SiteId.FOURKHD, MediaKind.PHOTO, "p.example")

            val vm = SearchViewModel(
                dependencies = SearchViewModelDependencies(
                    siteRegistry = SiteRegistry(listOf(video, comic, comic2, serial, photo)),
                    preferencesRepository = harness.preferencesRepository,
                    searchHistoryRepository = harness.searchHistoryRepository,
                    subscriptionRepository = harness.subscriptionRepository,
                    historyRepository = harness.historyRepository,
                    shelfRepository = harness.shelfRepository,
                    dispatchers = harness.dispatchers,
                ),
            )
            advanceUntilIdle()

            suspend fun persisted() = harness.preferencesRepository.currentSettings().crossSearchSiteIds

            // 默认空列表语义为「全部站点」
            assertEquals(emptyList<SiteId>(), persisted())
            assertEquals(
                listOf(SiteId.R34V, SiteId.NHENTAI, SiteId.JMCOMIC, SiteId.GUAZIMANHUA, SiteId.FOURKHD),
                vm.uiState.first().selectedCrossSiteIds,
            )

            // 全选状态下按分类取消：视频整组被移除
            vm.toggleCrossSearchSitesByKind(MediaKind.VIDEO)
            advanceUntilIdle()
            assertEquals(
                listOf(SiteId.NHENTAI, SiteId.JMCOMIC, SiteId.GUAZIMANHUA, SiteId.FOURKHD),
                persisted(),
            )

            // 再次切换该分类：整组加回，恢复「全部」并持久化为空
            vm.toggleCrossSearchSitesByKind(MediaKind.VIDEO)
            advanceUntilIdle()
            assertEquals(emptyList<SiteId>(), persisted())

            // 显式指定站点子集
            vm.applyCrossSearchSites(listOf(SiteId.NHENTAI, SiteId.GUAZIMANHUA))
            advanceUntilIdle()
            assertEquals(listOf(SiteId.NHENTAI, SiteId.GUAZIMANHUA), persisted())
            vm.uiState.test {
                advanceUntilIdle()
                assertEquals(
                    listOf(SiteId.NHENTAI, SiteId.GUAZIMANHUA),
                    expectMostRecentItem().selectedCrossSiteIds,
                )
                cancelAndIgnoreRemainingEvents()
            }

            // 仅在选中集合内对该分类做移除
            vm.toggleCrossSearchSitesByKind(MediaKind.SERIAL_COMIC)
            advanceUntilIdle()
            assertEquals(listOf(SiteId.NHENTAI), persisted())

            // 部分选中的分类再次切换时整组并入
            vm.toggleCrossSearchSitesByKind(MediaKind.COMIC)
            advanceUntilIdle()
            assertEquals(listOf(SiteId.NHENTAI, SiteId.JMCOMIC), persisted())

            // 移除后将为空时保留原选择
            vm.toggleCrossSearchSitesByKind(MediaKind.COMIC)
            advanceUntilIdle()
            assertEquals(listOf(SiteId.NHENTAI, SiteId.JMCOMIC), persisted())

            // 空集合应用无效，不会清空选择
            vm.applyCrossSearchSites(emptyList())
            advanceUntilIdle()
            assertEquals(listOf(SiteId.NHENTAI, SiteId.JMCOMIC), persisted())

            // 一键全选回到默认「全部」
            vm.selectAllCrossSearchSites()
            advanceUntilIdle()
            assertEquals(emptyList<SiteId>(), persisted())
        }

    @Test
    fun `cancelled discovery load does not poison discovery cache with empty results`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        var homeCalls = 0
        val siteA = FakeSitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.R34V,
                displayName = "Rule34Video",
                shortName = "R34V",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "rule34video.com",
            ),
            homeHandler = {
                homeCalls += 1
                if (homeCalls == 1) {
                    throw kotlinx.coroutines.CancellationException("cancelled on switch")
                }
                HomeFeed(
                    siteId = SiteId.R34V,
                    primaryFeedPage = FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, "hot-1", MediaKind.VIDEO))),
                )
            },
        )
        val siteB = FakeSitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.IWARA,
                displayName = "Iwara",
                shortName = "Iwara",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "www.iwara.tv",
            ),
        )
        harness.preferencesRepository.sites.setActiveSiteId(SiteId.R34V)

        val vm = SearchViewModel(
            initialRoute = RavenRoute.Search(),
            dependencies = SearchViewModelDependencies(
                siteRegistry = SiteRegistry(listOf(siteA, siteB)),
                preferencesRepository = harness.preferencesRepository,
                searchHistoryRepository = harness.searchHistoryRepository,
                subscriptionRepository = harness.subscriptionRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
            ),
        )

        vm.uiState.test {
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().hotWorksRanking.isEmpty())

            // Switch away and back; since empty/cancelled result was NOT cached, R34V fetches again
            harness.preferencesRepository.sites.setActiveSiteId(SiteId.IWARA)
            advanceUntilIdle()
            harness.preferencesRepository.sites.setActiveSiteId(SiteId.R34V)
            advanceUntilIdle()

            assertEquals(listOf("hot-1"), expectMostRecentItem().hotWorksRanking.map { it.id })
            assertEquals(2, homeCalls)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `stale request that lands after clear does not surface results`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val r34 = FakeSitePlugin(
                descriptor = SiteDescriptor(SiteId.R34V, "R34V", primaryKind = MediaKind.VIDEO, defaultHost = "r34.example"),
                searchHandler = { req ->
                    delay(200)
                    FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, "res_${req.query}", MediaKind.VIDEO)))
                },
            )
            harness.preferencesRepository.sites.setActiveSiteId(SiteId.R34V)
            val vm = SearchViewModel(
                dependencies = SearchViewModelDependencies(
                    siteRegistry = SiteRegistry(listOf(r34)),
                    preferencesRepository = harness.preferencesRepository,
                    searchHistoryRepository = harness.searchHistoryRepository,
                    subscriptionRepository = harness.subscriptionRepository,
                    historyRepository = harness.historyRepository,
                    shelfRepository = harness.shelfRepository,
                    dispatchers = harness.dispatchers,
                ),
            )

            vm.uiState.test {
                advanceUntilIdle()
                vm.updateQuery("old query")
                vm.submitSearch()
                // Clear before the 200ms response arrives.
                vm.clearQuery()
                advanceUntilIdle()

                val cleared = expectMostRecentItem()
                assertEquals("", cleared.query)
                assertTrue(cleared.singleSiteItems.isEmpty())
                cancelAndIgnoreRemainingEvents()
            }
        }
}
