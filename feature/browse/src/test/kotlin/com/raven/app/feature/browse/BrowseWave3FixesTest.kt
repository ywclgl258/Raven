package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseWave3FixesTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class EmptyPrivateLibraryDao : PrivateLibraryDao {
        private val flow = MutableStateFlow<List<PrivateLibraryIdentity>>(emptyList())
        override fun observeHiddenLibrary(): Flow<List<PrivateLibraryIdentity>> = flow
        override suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity> = flow.value
    }

    @Test
    fun `P0-18 date input normalizes 8-digit numbers and blocks apply on invalid or inverted range`() {
        assertEquals("2026-01-01", normalizeDateRangeInput("20260101"))
        assertEquals("2026-01-05", normalizeDateRangeInput("2026-01-05"))

        val validAuto = validateDateRangeInputs("20260101", "20261231")
        assertTrue(validAuto.canApply)
        assertEquals("2026-01-01", validAuto.normalizedFrom)
        assertEquals("2026-12-31", validAuto.normalizedTo)
        assertFalse(validAuto.isRangeInverted)

        val invalidFrom = validateDateRangeInputs("2026-13-45", "")
        assertFalse(invalidFrom.canApply)
        assertFalse(invalidFrom.fromValid)
        assertTrue(invalidFrom.toValid)

        val inverted = validateDateRangeInputs("2026-05-01", "2026-01-01")
        assertFalse(inverted.canApply)
        assertTrue(inverted.isRangeInverted)
        assertTrue(inverted.fromValid && inverted.toValid)
    }

    @Test
    fun `P0-17 switching search mode cancels in-flight cross-site searchJob and resets stale results`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val gate = CompletableDeferred<Unit>()
            var cancelled = false

            val slowSite = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "R34V",
                    shortName = "R34V",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "r34.example",
                    capabilities = setOf(SiteCapability.SEARCH),
                ),
                searchHandler = {
                    try {
                        gate.await()
                        FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, "late-1")))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        cancelled = true
                        throw e
                    }
                },
            )

            val vm = SearchViewModel(
                initialRoute = RavenRoute.Search(crossSite = true),
                siteRegistry = SiteRegistry(listOf(slowSite)),
                preferencesRepository = harness.preferencesRepository,
                searchHistoryRepository = harness.searchHistoryRepository,
                subscriptionRepository = harness.subscriptionRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                vm.updateQuery("elf")
                vm.submitSearch()
                mainDispatcherRule.dispatcher.scheduler.runCurrent()

                // Switch mode while cross-site search is still suspended on gate
                vm.setMode(SearchMode.SINGLE_SITE)
                advanceUntilIdle()

                assertTrue("CrossSiteSearchRunner.cancelAll() must cancel main searchJob", cancelled)
                val state = expectMostRecentItem()
                assertEquals(SearchMode.SINGLE_SITE, state.mode)
                assertFalse(state.isCrossSiteSearching)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `P0-10 removing a merged history chip deletes matching query and scope across all sites without resurrection`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            harness.preferencesRepository.setActiveSiteId(SiteId.R34V)
            harness.searchHistoryRepository.recordSearch(SiteId.R34V, "blonde", SearchScope.ALL)
            harness.nowMs += 1_000
            harness.searchHistoryRepository.recordSearch(SiteId.NHENTAI, "blonde", SearchScope.ALL)
            harness.nowMs += 1_000
            harness.searchHistoryRepository.recordSearch(SiteId.GLOBAL, "blonde", SearchScope.ALL)

            val vm = SearchViewModel(
                siteRegistry = SiteRegistry(emptyList()),
                preferencesRepository = harness.preferencesRepository,
                searchHistoryRepository = harness.searchHistoryRepository,
                subscriptionRepository = harness.subscriptionRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val before = expectMostRecentItem()
                val chip = before.searchHistory.single { it.query == "blonde" }
                vm.removeHistoryEntry(chip)
                advanceUntilIdle()

                val after = expectMostRecentItem()
                assertTrue(after.searchHistory.none { it.query == "blonde" })
                assertTrue(harness.searchHistoryRepository.observeAll(limit = 30).first().isEmpty())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `P0-09 private space lock refreshes Home Explore Search visible sites and evicts discovery cache`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val privateLibrary = PrivateLibraryAccess(
                settings = harness.settingsDataStore,
                dao = EmptyPrivateLibraryDao(),
                scope = backgroundScope,
            )
            harness.preferencesRepository.setSiteHidden(SiteId.NHENTAI, true)
            harness.preferencesRepository.setActiveSiteId(SiteId.R34V)

            val r34 = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "R34V",
                    shortName = "R34V",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "r34.example",
                    capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH),
                ),
                homeHandler = { HomeFeed(siteId = SiteId.R34V, primaryFeedPage = FeedPage(emptyList())) },
                feedHandler = { FeedPage(emptyList()) },
                searchHandler = { FeedPage(emptyList()) },
            )
            val nhentai = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.NHENTAI,
                    displayName = "nHentai",
                    shortName = "nHentai",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "nhentai.net",
                    capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH),
                ),
                homeHandler = {
                    HomeFeed(
                        siteId = SiteId.NHENTAI,
                        primaryFeedPage = FeedPage(
                            items = listOf(
                                sampleMediaItem(
                                    siteId = SiteId.NHENTAI,
                                    id = "secret-1",
                                    kind = MediaKind.COMIC,
                                    tags = listOf(TagRef("blonde", "blonde")),
                                ),
                            ),
                        ),
                    )
                },
                feedHandler = { FeedPage(emptyList()) },
                searchHandler = { FeedPage(emptyList()) },
            )
            val registry = SiteRegistry(listOf(r34, nhentai))

            val homeVm = HomeViewModel(
                siteRegistry = registry,
                preferencesRepository = harness.preferencesRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                browsePositionRepository = harness.browsePositionRepository,
                dispatchers = harness.dispatchers,
                privateLibrary = privateLibrary,
            )
            val exploreVm = ExploreViewModel(
                siteRegistry = registry,
                preferencesRepository = harness.preferencesRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                browsePositionRepository = harness.browsePositionRepository,
                dispatchers = harness.dispatchers,
                privateLibrary = privateLibrary,
            )
            val searchVm = SearchViewModel(
                siteRegistry = registry,
                preferencesRepository = harness.preferencesRepository,
                searchHistoryRepository = harness.searchHistoryRepository,
                subscriptionRepository = harness.subscriptionRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
                privateLibrary = privateLibrary,
            )
            val activeDiscoverySite = MutableStateFlow(SiteId.NHENTAI)
            val discoveryController = SearchDiscoveryController(
                dispatchers = harness.dispatchers,
                siteRegistry = registry,
                activeSiteIdFlow = activeDiscoverySite,
                visibilityFlow = privateLibrary.observe(),
            )

            homeVm.uiState.test {
                advanceUntilIdle()
                // Locked: NHENTAI must be hidden
                assertEquals(listOf(SiteId.R34V), expectMostRecentItem().allSites.map { it.id })

                // Unlock: NHENTAI becomes visible immediately
                privateLibrary.unlock()
                advanceUntilIdle()
                assertEquals(listOf(SiteId.R34V, SiteId.NHENTAI), expectMostRecentItem().allSites.map { it.id })

                // Populate discovery cache for hidden site while unlocked, then lock to verify eviction
                discoveryController.flow.test {
                    advanceUntilIdle()
                    expectMostRecentItem()
                    assertTrue(SiteId.NHENTAI in discoveryController.cachedSiteIdsForTest())

                    privateLibrary.lock()
                    advanceUntilIdle()
                    val lockedSnap = expectMostRecentItem()
                    assertTrue(lockedSnap.works.isEmpty())
                    assertFalse(SiteId.NHENTAI in discoveryController.cachedSiteIdsForTest())
                    cancelAndIgnoreRemainingEvents()
                }
                assertEquals(listOf(SiteId.R34V), expectMostRecentItem().allSites.map { it.id })
                cancelAndIgnoreRemainingEvents()
            }

            exploreVm.uiState.test {
                advanceUntilIdle()
                assertEquals(listOf(SiteId.R34V), expectMostRecentItem().allSites.map { it.id })
                cancelAndIgnoreRemainingEvents()
            }

            searchVm.uiState.test {
                advanceUntilIdle()
                // Attempting to apply hidden site to cross-site search while locked must strip it
                searchVm.applyCrossSearchSites(listOf(SiteId.R34V, SiteId.NHENTAI))
                searchVm.toggleCrossSearchSitesByKind(MediaKind.COMIC)
                advanceUntilIdle()
                val s = expectMostRecentItem()
                assertEquals(listOf(SiteId.R34V), s.selectedCrossSiteIds)
                assertEquals(listOf(SiteId.R34V), s.searchableSites.map { it.id })
                cancelAndIgnoreRemainingEvents()
            }

            harness.preferencesRepository.setSiteHidden(SiteId.R34V, true)
            advanceUntilIdle()
            val requestsBefore = listOf(r34.homeRequests.size, nhentai.homeRequests.size,
                r34.feedRequests.size, nhentai.feedRequests.size, r34.searchRequests.size, nhentai.searchRequests.size)
            homeVm.uiState.test {
                homeVm.refresh()
                advanceUntilIdle()
                val hidden = expectMostRecentItem()
                assertNull(hidden.activeSite)
                assertTrue(hidden.allSites.isEmpty())
                cancelAndIgnoreRemainingEvents()
            }
            exploreVm.uiState.test {
                exploreVm.refresh()
                advanceUntilIdle()
                val hidden = expectMostRecentItem()
                assertNull(hidden.activeSite)
                assertTrue(hidden.items.isEmpty())
                cancelAndIgnoreRemainingEvents()
            }
            searchVm.uiState.test {
                searchVm.updateQuery("unavailable")
                searchVm.submitSearch(overrideSingleSiteId = SiteId.R34V)
                advanceUntilIdle()
                val hidden = expectMostRecentItem()
                assertNull(hidden.activeSite)
                assertTrue(hidden.searchableSites.isEmpty())
                cancelAndIgnoreRemainingEvents()
            }
            assertEquals(requestsBefore, listOf(r34.homeRequests.size, nhentai.homeRequests.size,
                r34.feedRequests.size, nhentai.feedRequests.size, r34.searchRequests.size, nhentai.searchRequests.size))
        }

    @Test
    fun `RC-5 blockedTermsEnabled toggle controls loadHome excludeTags, client filter, auto-skip pagination, and limited notice`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            harness.blockedTermsRepository.addTerm(SiteId.GLOBAL, "guro")

            val siteNoTags = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "R34V",
                    shortName = "R34V",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "r34.example",
                    capabilities = setOf(SiteCapability.FEED), // Neither LISTING_TAGS nor SERVER_EXCLUDE_TAGS
                ),
                homeWithExcludeHandler = { _, _ ->
                    // Page 1 all blocked -> triggers bounded auto-skip to page 2!
                    HomeFeed(
                        siteId = SiteId.R34V,
                        primaryFeedPage = FeedPage(
                            items = listOf(
                                sampleMediaItem(
                                    SiteId.R34V,
                                    "p1_blocked",
                                    kind = MediaKind.COMIC,
                                    tags = listOf(TagRef("guro", "guro")),
                                ),
                            ),
                            hasMore = true,
                            nextPage = 2,
                        ),
                    )
                },
                feedHandler = { req ->
                    when (req.page) {
                        2 -> FeedPage(
                            items = listOf(
                                sampleMediaItem(
                                    SiteId.R34V,
                                    "p2_blocked",
                                    kind = MediaKind.COMIC,
                                    tags = listOf(TagRef("guro", "guro")),
                                ),
                            ),
                            hasMore = true,
                            nextPage = 3,
                        )
                        else -> FeedPage(
                            items = listOf(
                                sampleMediaItem(
                                    SiteId.R34V,
                                    "p3_clean",
                                    kind = MediaKind.COMIC,
                                    tags = listOf(TagRef("blonde", "blonde")),
                                ),
                            ),
                            hasMore = false,
                        )
                    }
                },
            )

            val vm = HomeViewModel(
                siteRegistry = SiteRegistry(listOf(siteNoTags)),
                preferencesRepository = harness.preferencesRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                browsePositionRepository = harness.browsePositionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val filtered = expectMostRecentItem()
                // Page 1 passed excludeTags to loadHome(language, excludeTags)
                assertTrue(siteNoTags.homeExcludeRequests.isNotEmpty())
                assertTrue("guro" in siteNoTags.homeExcludeRequests.first().second)
                // Auto-skipped pages 1 & 2 and surfaced page 3 clean item
                assertEquals(listOf("p3_clean"), filtered.primaryItems.map { it.id })
                assertTrue(filtered.filteredOutCount >= 2)
                assertTrue(filtered.showLimitedTagBlockNotice)

                // Disable blockedTermsEnabled -> skips excludeTags AND client filter AND hides limited notice
                harness.preferencesRepository.setBlockedTermsEnabled(false)
                vm.refresh()
                advanceUntilIdle()

                val unfiltered = expectMostRecentItem()
                assertTrue(siteNoTags.homeExcludeRequests.last().second.isEmpty())
                assertEquals(listOf("p1_blocked"), unfiltered.primaryItems.map { it.id })
                assertFalse(unfiltered.showLimitedTagBlockNotice)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `B-P0-5 resolveDirectoryResults splits directory scope from photo scope on mixed plugin`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val mixedPlugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "GalleryEpic",
                    shortName = "GalleryEpic",
                    primaryKind = MediaKind.PHOTO,
                    defaultHost = "galleryepic.example",
                    capabilities = setOf(SiteCapability.SEARCH),
                    searchScopes = listOf(SearchScope.ALL, SearchScope.AUTHOR),
                ),
                isDirectorySearchByScope = { scope -> scope == SearchScope.ALL },
                searchHandler = { req ->
                    if (req.scope == SearchScope.ALL) {
                        FeedPage(
                            items = listOf(
                                sampleMediaItem(
                                    SiteId.R34V,
                                    "dir_1",
                                    kind = MediaKind.PHOTO,
                                    extra = mapOf(
                                        "isDirectoryEntry" to "true",
                                        "directorySection" to "models",
                                        "directorySlug" to "alice",
                                    ),
                                ),
                            ),
                        )
                    } else {
                        FeedPage(
                            items = listOf(
                                sampleMediaItem(SiteId.R34V, "photo_1", kind = MediaKind.PHOTO),
                            ),
                        )
                    }
                },
            )

            val vm = SearchViewModel(
                siteRegistry = SiteRegistry(listOf(mixedPlugin)),
                preferencesRepository = harness.preferencesRepository,
                searchHistoryRepository = harness.searchHistoryRepository,
                subscriptionRepository = harness.subscriptionRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                vm.updateQuery("alice")
                vm.submitSearch()
                advanceUntilIdle()
                assertTrue(expectMostRecentItem().singleSiteIsDirectory)

                vm.selectScope(SearchScope.AUTHOR)
                vm.submitSearch()
                advanceUntilIdle()
                val photoState = expectMostRecentItem()
                assertFalse(photoState.singleSiteIsDirectory)
                assertEquals(listOf("photo_1"), photoState.singleSiteItems.map { it.id })
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `RC-3 AUDIO home uses masonry waterfall layout and preserves primaryItems and sections`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val audioSite = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.ASMR100,
                    displayName = "ASMR100",
                    shortName = "ASMR100",
                    primaryKind = MediaKind.AUDIO,
                    defaultHost = "asmr100.example",
                    capabilities = setOf(SiteCapability.FEED),
                ),
                homeHandler = {
                    val topAudio = sampleMediaItem(SiteId.ASMR100, "rj01", kind = MediaKind.AUDIO, title = "Whisper")
                    HomeFeed(
                        siteId = SiteId.ASMR100,
                        heroItems = emptyList(),
                        sections = listOf(
                            FeedSection(id = "popular", title = "人气音声 Top 10", items = listOf(topAudio)),
                        ),
                        primaryFeedPage = FeedPage(items = listOf(topAudio)),
                    )
                },
            )
            harness.preferencesRepository.setActiveSiteId(SiteId.ASMR100)

            val vm = HomeViewModel(
                siteRegistry = SiteRegistry(listOf(audioSite)),
                preferencesRepository = harness.preferencesRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                browsePositionRepository = harness.browsePositionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val state = expectMostRecentItem()
                assertTrue(state.isAudioHome)
                assertFalse(state.usesCinemaLayout)
                assertEquals(listOf("rj01"), state.primaryItems.map { it.id })
                assertEquals(listOf("人气音声 Top 10"), state.sections.map { it.title })
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `B-P1-2 page-1 browse position save does not clobber active deeper restored anchor`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val site = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.NHENTAI,
                    displayName = "nHentai",
                    shortName = "nHentai",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "nhentai.net",
                    capabilities = setOf(SiteCapability.FEED),
                ),
                homeHandler = {
                    HomeFeed(
                        siteId = SiteId.NHENTAI,
                        primaryFeedPage = FeedPage(
                            items = listOf(sampleMediaItem(SiteId.NHENTAI, "w1", kind = MediaKind.COMIC)),
                            hasMore = true,
                            nextPage = 2,
                        ),
                    )
                },
            )
            harness.preferencesRepository.setActiveSiteId(SiteId.NHENTAI)
            harness.browsePositionRepository.save(
                BrowsePosition(
                    positionKey = HomeViewModel.homePositionKey(SiteId.NHENTAI, ComicLanguage.ALL),
                    siteId = SiteId.NHENTAI,
                    workId = "w_page5",
                    throughPage = 5,
                    updatedAt = harness.nowMs,
                ),
            )

            val vm = HomeViewModel(
                siteRegistry = SiteRegistry(listOf(site)),
                preferencesRepository = harness.preferencesRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                browsePositionRepository = harness.browsePositionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                assertEquals(5, expectMostRecentItem().restoredPosition?.throughPage)

                // Initial page-1 scroll report must NOT overwrite the pending page-5 restore banner
                vm.saveBrowsePosition(workId = "w1", throughPage = 1)
                advanceUntilIdle()
                val stored = harness.browsePositionRepository.get(
                    HomeViewModel.homePositionKey(SiteId.NHENTAI, ComicLanguage.ALL),
                )
                assertEquals("w_page5", stored?.workId)
                assertEquals(5, stored?.throughPage)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `Explore section switch clears stale unsupported sort and site incognito blocks search history`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val secA = SiteSectionSpec(
                id = "sec_a",
                title = "分区A",
                defaultSort = FeedSort.NEWEST,
            )
            val secB = SiteSectionSpec(
                id = "sec_b",
                title = "分区B",
                defaultSort = FeedSort.POPULAR,
            )
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "R34V",
                    shortName = "R34V",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "r34.example",
                    capabilities = setOf(SiteCapability.EXPLORE, SiteCapability.SEARCH),
                    sections = listOf(secA, secB),
                ),
                supportedFeedSortsProvider = { req ->
                    when (req.section) {
                        "sec_a" -> listOf(FeedSort.NEWEST, FeedSort.RATING)
                        "sec_b" -> listOf(FeedSort.POPULAR)
                        else -> listOf(FeedSort.NEWEST)
                    }
                },
                feedHandler = { FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, "x1"))) },
                searchHandler = { FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, "s1"))) },
            )

            val exploreVm = ExploreViewModel(
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                browsePositionRepository = harness.browsePositionRepository,
                dispatchers = harness.dispatchers,
            )

            exploreVm.uiState.test {
                advanceUntilIdle()
                exploreVm.selectSection(secA)
                exploreVm.selectSort(FeedSort.RATING)
                advanceUntilIdle()
                assertEquals(FeedSort.RATING, expectMostRecentItem().filter.sort)

                // secB does not support RATING -> should reset to secB.defaultSort (POPULAR)
                exploreVm.selectSection(secB)
                advanceUntilIdle()
                assertEquals(FeedSort.POPULAR, expectMostRecentItem().filter.sort)
                cancelAndIgnoreRemainingEvents()
            }

            // Per-site incognito via SiteFunctionsViewModel skips SearchViewModel history recording
            val functionsVm = SiteFunctionsViewModel(
                route = RavenRoute.SiteFunctions(siteId = SiteId.R34V.value),
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                favoriteRepository = harness.favoriteRepository,
                downloadStateRepository = harness.downloadStateRepository,
                subscriptionRepository = harness.subscriptionRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                dispatchers = harness.dispatchers,
            )
            functionsVm.setSiteIncognito(true)
            advanceUntilIdle()
            assertTrue(harness.preferencesRepository.currentSettings().isIncognitoForSite(SiteId.R34V))

            val searchVm = SearchViewModel(
                siteRegistry = SiteRegistry(listOf(plugin)),
                preferencesRepository = harness.preferencesRepository,
                searchHistoryRepository = harness.searchHistoryRepository,
                subscriptionRepository = harness.subscriptionRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                shelfRepository = harness.shelfRepository,
                dispatchers = harness.dispatchers,
            )
            searchVm.updateQuery("secret")
            searchVm.submitSearch()
            advanceUntilIdle()
            assertTrue(harness.searchHistoryRepository.observeAll(limit = 30).first().isEmpty())
        }

    @Test
    fun `Phase 3 formatters compute remaining minutes, exclude syntax tokens, and kind-aware sort labels`() {
        assertEquals("剩余 10 分钟", formatContinueWatchingSubtitle(positionMs = 60_000L, durationMs = 660_000L))
        assertEquals("剩余不足 1 分钟", formatContinueWatchingSubtitle(positionMs = 580_000L, durationMs = 600_000L))
        assertEquals("10:00", formatContinueWatchingSubtitle(positionMs = 600_000L, durationMs = 0L))

        assertEquals("-", appendExcludeTagToken(""))
        assertEquals("blonde -", appendExcludeTagToken("blonde"))
        assertEquals("blonde -guro", appendExcludeTagToken("blonde", "guro"))
        assertEquals("blonde -\"big breasts\"", appendExcludeTagToken("blonde", "big breasts"))

        assertEquals("最多播放", FeedSort.VIEWS.displayLabel(MediaKind.VIDEO))
        assertEquals("最多浏览", FeedSort.VIEWS.displayLabel(MediaKind.COMIC))
        assertEquals("最多浏览", FeedSort.VIEWS.displayLabel(MediaKind.PHOTO))
    }
}
