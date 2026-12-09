package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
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

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `persists per-site explore filters across site switches and clears cleanly`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            harness.preferencesRepository.sites.setActiveSiteId(SiteId.R34V)
            val r34Sections = listOf(
                SiteSectionSpec(id = "latest", title = "最新更新", defaultSort = FeedSort.NEWEST),
                SiteSectionSpec(id = "popular", title = "热门视频", category = "hot", defaultSort = FeedSort.VIEWS),
            )
            val r34Plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "Rule34Video",
                    shortName = "R34V",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "rule34video.com",
                    feedSorts = listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.RATING),
                    sections = r34Sections,
                    capabilities = setOf(SiteCapability.EXPLORE, SiteCapability.DIRECTORY),
                ),
                feedHandler = { req ->
                    FeedPage(
                        items = listOf(
                            sampleMediaItem(
                                SiteId.R34V,
                                "${req.section}_${req.sort.name}_p${req.page}",
                                MediaKind.VIDEO,
                            ),
                        ),
                        hasMore = false,
                    )
                },
                directoryHandler = { _, _, _ -> emptyList() },
                directorySectionsList = listOf(SiteSectionSpec(id = "tags", title = "标签", isDirectory = true)),
            )

            val ehPlugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.EHENTAI,
                    displayName = "E-Hentai",
                    shortName = "E-Hentai",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "e-hentai.org",
                    capabilities = setOf(SiteCapability.EXPLORE, SiteCapability.LANGUAGE_FILTER),
                    sections = listOf(
                        SiteSectionSpec(id = "doujinshi", title = "同人志", category = "doujinshi"),
                    ),
                ),
                feedHandler = { req ->
                    FeedPage(
                        items = listOf(
                            sampleMediaItem(
                                SiteId.EHENTAI,
                                "eh_${req.language.name}_${req.category.orEmpty()}_p${req.page}",
                                MediaKind.COMIC,
                            ),
                        ),
                        hasMore = false,
                    )
                },
            )

            val vm = ExploreViewModel(
                siteRegistry = SiteRegistry(listOf(r34Plugin, ehPlugin)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val initial = expectMostRecentItem()
                assertEquals(SiteId.R34V, initial.activeSite?.id)
                assertEquals(1, initial.directorySections.size)
                assertTrue(r34Plugin.feedRequests.isEmpty())

                // Select section + sort on R34V -> persisted
                vm.selectSection(r34Sections[1])
                vm.selectSort(FeedSort.RATING)
                advanceUntilIdle()
                val filteredR34 = expectMostRecentItem()
                assertEquals("popular", filteredR34.filter.section)
                assertEquals("hot", filteredR34.filter.category)
                assertEquals(FeedSort.RATING, filteredR34.filter.sort)
                assertTrue(filteredR34.hasActiveFilter)
                assertEquals(
                    "popular",
                    harness.preferencesRepository.currentSettings().exploreFilterFor(SiteId.R34V).section,
                )

                // A filter event queued during a switch still belongs to the originating site.
                vm.selectSite(SiteId.EHENTAI)
                vm.selectSort(FeedSort.VIEWS, siteId = SiteId.R34V)
                advanceUntilIdle()
                val afterSwitch = harness.preferencesRepository.currentSettings()
                assertEquals(SiteId.R34V, afterSwitch.activeSiteId)
                assertTrue(ehPlugin.feedRequests.isEmpty())
                assertEquals(FeedSort.VIEWS, afterSwitch.exploreFilterFor(SiteId.R34V).sort)
                assertTrue(afterSwitch.exploreFilterFor(SiteId.EHENTAI).isEmpty)
                vm.selectLanguage(ComicLanguage.CHINESE)
                advanceUntilIdle()
                val ehChinese = expectMostRecentItem()
                assertEquals(ComicLanguage.CHINESE, ehChinese.filter.language)
                assertEquals(MediaKind.COMIC, ehChinese.effectiveMediaKind)

                // Switch back to R34V -> persisted filter restored
                vm.selectSite(SiteId.R34V)
                advanceUntilIdle()
                val restoredR34 = expectMostRecentItem()
                assertEquals("popular", restoredR34.filter.section)
                assertEquals(FeedSort.VIEWS, restoredR34.filter.sort)

                // Clear filters -> resets cleanly
                vm.clearFilters()
                advanceUntilIdle()
                val cleared = expectMostRecentItem()
                assertFalse(cleared.hasActiveFilter)
                assertTrue(harness.preferencesRepository.currentSettings().exploreFilterFor(SiteId.R34V).isEmpty)

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `cursor pagination advances through duplicate results and retries the failed request`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            var failPage4 = true

            val ehPlugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "CursorSite",
                    shortName = "Cursor",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "cursor.example",
                    capabilities = setOf(SiteCapability.EXPLORE),
                ),
                feedHandler = { req ->
                    when (req.page) {
                        1 -> FeedPage(
                            items = listOf(
                                sampleMediaItem(SiteId.R34V, "g1", MediaKind.COMIC),
                                sampleMediaItem(SiteId.R34V, "g2", MediaKind.COMIC),
                            ),
                            nextPage = 2,
                            nextCursor = "cursor_abc",
                            hasMore = true,
                        )
                        2 -> FeedPage(
                            items = listOf(sampleMediaItem(SiteId.R34V, "g2", MediaKind.COMIC)),
                            nextPage = 4,
                            nextCursor = "cursor_def",
                            hasMore = true,
                        )
                        4 -> {
                            if (failPage4) {
                                throw SiteException.Network("Timeout on page 4", siteId = SiteId.R34V)
                            }
                            FeedPage(
                                items = listOf(
                                    sampleMediaItem(SiteId.R34V, "g2", MediaKind.COMIC), // duplicate
                                    sampleMediaItem(SiteId.R34V, "g3", MediaKind.COMIC),
                                ),
                                nextPage = null,
                                nextCursor = null,
                                hasMore = false,
                            )
                        }
                        else -> error("Unexpected request page ${req.page}")
                    }
                },
            )

            val vm = ExploreViewModel(
                siteRegistry = SiteRegistry(listOf(ehPlugin)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                vm.openResults()
                advanceUntilIdle()
                val p1 = expectMostRecentItem()
                assertEquals(listOf("g1", "g2"), p1.items.map { it.id })
                assertTrue(p1.hasMore)

                vm.loadNextPage()
                advanceUntilIdle()
                val afterErr = expectMostRecentItem()
                assertEquals(listOf("g1", "g2"), afterErr.items.map { it.id })
                assertEquals("Timeout on page 4", afterErr.paginationErrorMessage)
                assertEquals(2, afterErr.currentPage)
                assertEquals(
                    listOf(1 to null, 2 to "cursor_abc", 4 to "cursor_def"),
                    ehPlugin.feedRequests.map { it.page to it.cursor },
                )
                assertTrue(afterErr.hasMore)

                failPage4 = false
                vm.loadNextPage()
                advanceUntilIdle()
                val retried = expectMostRecentItem()
                assertNull(retried.paginationErrorMessage)
                assertEquals(listOf("g1", "g2", "g3"), retried.items.map { it.id })
                assertEquals(4, retried.currentPage)
                assertFalse(retried.hasMore)
                val request = ehPlugin.feedRequests.last()
                assertEquals(4, request.page)
                assertEquals("cursor_def", request.cursor)

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `selecting sites and sections increments visit counts and sorts both lists descending`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val sections = listOf(
                SiteSectionSpec(id = "latest", title = "最新"),
                SiteSectionSpec(id = "popular", title = "热门"),
                SiteSectionSpec(id = "top_rated", title = "好评"),
            )
            val hanime = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.HANIME1,
                    displayName = "Hanime1",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "hanime1.me",
                    sections = sections,
                    capabilities = setOf(SiteCapability.EXPLORE),
                ),
                feedHandler = { FeedPage(items = emptyList()) },
            )
            val r34 = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "Rule34Video",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "rule34video.com",
                    sections = sections,
                    capabilities = setOf(SiteCapability.EXPLORE),
                ),
                feedHandler = { FeedPage(items = emptyList()) },
            )
            val nhentai = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.NHENTAI,
                    displayName = "nhentai",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "nhentai.net",
                    capabilities = setOf(SiteCapability.EXPLORE),
                ),
                feedHandler = { FeedPage(items = emptyList()) },
            )

            val vm = ExploreViewModel(
                siteRegistry = SiteRegistry(listOf(hanime, r34, nhentai)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val initial = expectMostRecentItem()
                assertEquals(listOf(SiteId.HANIME1, SiteId.R34V, SiteId.NHENTAI), initial.allSites.map { it.id })
                assertEquals(listOf("latest", "popular", "top_rated"), initial.availableSections.map { it.id })

                // Open top_rated twice & popular once -> top_rated leads, popular second
                vm.selectSection(sections[1])
                vm.selectSection(sections[2])
                vm.selectSection(sections[2])
                // Open NHENTAI 3 times, R34V 2 times, HANIME1 once -> [NHENTAI(3), R34V(2), HANIME1(1)]
                vm.selectSite(SiteId.NHENTAI)
                vm.selectSite(SiteId.R34V)
                vm.selectSite(SiteId.NHENTAI)
                vm.selectSite(SiteId.R34V)
                vm.selectSite(SiteId.NHENTAI)
                advanceUntilIdle()

                // Verify section counts on HANIME1 persisted & sorted (switches HANIME1 -> count = 1)
                vm.selectSite(SiteId.HANIME1)
                advanceUntilIdle()

                val reordered = expectMostRecentItem()
                assertEquals(
                    listOf(SiteId.NHENTAI, SiteId.R34V, SiteId.HANIME1),
                    reordered.allSites.map { it.id },
                )
                assertEquals(
                    listOf("top_rated", "popular", "latest"),
                    reordered.availableSections.map { it.id },
                )
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `advanced and date filters persist, filter items, reset, and expose requested default section`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            harness.preferencesRepository.sites.setSiteExploreFilter(
                SiteId.R34V,
                ExploreFilterState(advancedFilters = AdvancedSearchFilters(excludeTags = listOf("legacy"))),
            )
            val sections = listOf(
                SiteSectionSpec(id = "latest", title = "最新更新", defaultSort = FeedSort.NEWEST),
                SiteSectionSpec(id = "popular", title = "热门视频", defaultSort = FeedSort.VIEWS),
            )
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "Rule34Video",
                    shortName = "R34V",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "rule34video.com",
                    capabilities = setOf(
                        SiteCapability.EXPLORE,
                        SiteCapability.ADVANCED_SEARCH,
                        SiteCapability.LANGUAGE_FILTER,
                    ),
                    sections = sections,
                    supportedFilters = setOf(
                        AdvancedFilterField.INCLUDE_TAGS,
                        AdvancedFilterField.EXCLUDE_TAGS,
                        AdvancedFilterField.CATEGORY,
                        AdvancedFilterField.PAGES,
                    ),
                ),
                feedHandler = { req ->
                    FeedPage(
                        items = listOf(
                            sampleMediaItem(
                                SiteId.R34V,
                                "old_${req.page}",
                                MediaKind.VIDEO,
                                dateLabel = "2024-06-01",
                            ),
                            sampleMediaItem(
                                SiteId.R34V,
                                "new_${req.page}",
                                MediaKind.VIDEO,
                                dateLabel = "2025-06-01",
                            ),
                        ),
                        hasMore = false,
                    )
                },
            )

            val vm = ExploreViewModel(
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val initial = expectMostRecentItem()
                assertTrue(initial.supportsAdvancedFilters)
                assertFalse(AdvancedFilterField.EXCLUDE_TAGS in initial.supportedFilters)
                assertFalse(initial.hasActiveFilter)
                assertTrue(plugin.feedRequests.isEmpty())
                assertEquals("latest", initial.requestedSectionSpec?.id)
                assertEquals("最新更新", initial.requestedSectionSpec?.title)
                assertNull(initial.selectedSectionSpec)
                vm.openResults()
                advanceUntilIdle()
                assertTrue(plugin.feedRequests.single().advancedFilters.isEmpty)
                assertEquals(setOf("old_1", "new_1"), expectMostRecentItem().items.map { it.id }.toSet())

                val filters = AdvancedSearchFilters(
                    includeTags = listOf("full_color"),
                    minPages = 20,
                    publishedFrom = "2024-01-01",
                    publishedTo = "2024-12-31",
                )
                vm.applyAdvancedFilters(filters.copy(excludeTags = listOf("unsupported")), ComicLanguage.CHINESE)
                advanceUntilIdle()
                val advanced = expectMostRecentItem()
                assertEquals(filters, advanced.filter.advancedFilters)
                assertEquals(ComicLanguage.CHINESE, advanced.filter.language)
                assertEquals(listOf("old_1"), advanced.items.map { it.id })
                val persisted = harness.preferencesRepository.currentSettings().exploreFilterFor(SiteId.R34V)
                assertEquals(filters, persisted.advancedFilters)
                assertEquals(ComicLanguage.CHINESE, persisted.language)
                assertEquals(filters, plugin.feedRequests.last().advancedFilters)

                vm.setDateRange("2025-01-01", "2025-06-30")
                advanceUntilIdle()
                val dated = expectMostRecentItem()
                assertEquals("2025-01-01", dated.filter.advancedFilters.publishedFrom)
                assertEquals("2025-06-30", dated.filter.advancedFilters.publishedTo)
                assertEquals(listOf("full_color"), dated.filter.advancedFilters.includeTags)
                assertEquals(20, dated.filter.advancedFilters.minPages)
                assertEquals(listOf("new_1"), dated.items.map { it.id })
                val persistedDated = harness.preferencesRepository.currentSettings().exploreFilterFor(SiteId.R34V)
                assertEquals("2025-01-01", persistedDated.advancedFilters.publishedFrom)

                vm.selectSection(sections[1])
                advanceUntilIdle()
                assertEquals("popular", expectMostRecentItem().requestedSectionSpec?.id)
                vm.selectSection(null)
                advanceUntilIdle()
                val backToDefault = expectMostRecentItem()
                assertNull(backToDefault.selectedSectionSpec)
                assertEquals("latest", backToDefault.requestedSectionSpec?.id)

                vm.resetAdvancedFilters()
                advanceUntilIdle()
                val reset = expectMostRecentItem()
                assertTrue(reset.filter.advancedFilters.isEmpty)
                assertEquals(ComicLanguage.CHINESE, reset.filter.language)
                assertEquals(setOf("old_1", "new_1"), reset.items.map { it.id }.toSet())
                val persistedReset = harness.preferencesRepository.currentSettings().exploreFilterFor(SiteId.R34V)
                assertTrue(persistedReset.advancedFilters.isEmpty)

                vm.selectLanguage(ComicLanguage.ALL)
                advanceUntilIdle()
                assertEquals(ComicLanguage.ALL, expectMostRecentItem().filter.language)
                cancelAndIgnoreRemainingEvents()
            }
        }
}
