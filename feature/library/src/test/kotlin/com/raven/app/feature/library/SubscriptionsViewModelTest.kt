package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.junit.rules.TemporaryFolder
import com.raven.app.core.database.repository.followSeries
import com.raven.app.core.database.repository.saveSavedSearch

@OptIn(ExperimentalCoroutinesApi::class)
class SubscriptionsViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `manual inbox refresh delivers unseen chapters once and keeps the baseline on catalog failure`() = runTest {
        val site = SiteId.MANGACOPY
        val oldChapter = sampleMedia(site, "series:1", MediaKind.SERIAL_COMIC)
        val newChapter = sampleMedia(site, "series:2", MediaKind.SERIAL_COMIC)
        var chapters = listOf(oldChapter)
        var fail = false
        val source = object : SeriesSource {
            override suspend fun loadChapters(seriesId: String): List<MediaItem> {
                assertEquals("series", seriesId)
                check(!fail) { "Incomplete catalog" }
                return chapters
            }
        }
        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(site, "Test Comic", defaultHost = "mangacopy.example", primaryKind = MediaKind.SERIAL_COMIC),
            seriesSource = source,
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = listOf(plugin))
        val repository = harness.subscriptionRepository
        repository.followSeries(SeriesFollow(site, "series", "Series", "https://mangacopy.example/comic/series"), chapters)
        val vm = createViewModel(harness)

        vm.uiState.test {
            advanceUntilIdle()
            vm.refreshAllUpdates()
            advanceUntilIdle()
            assertEquals(0, expectMostRecentItem().unreadSeriesCount)

            fail = true
            chapters = listOf(newChapter)
            vm.refreshAllUpdates()
            advanceUntilIdle()
            assertEquals(1, expectMostRecentItem().refreshProgress.failedSourceCount)

            fail = false
            chapters = listOf(oldChapter.copy(title = "Renamed"), newChapter)
            vm.refreshAllUpdates()
            advanceUntilIdle()
            val entry = expectMostRecentItem().inboxItems.single()
            assertEquals(InboxSourceKind.SERIES_FOLLOW, entry.sourceKind)
            assertEquals(newChapter.id, entry.item.id)
            assertFalse(entry.isRead)

            repository.deleteInboxItem(entry.id)
            vm.refreshAllUpdates()
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().inboxItems.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `background series sync limits catalog concurrency and reports only unseen chapters`() = runTest {
        val site = SiteId.MANGACOPY
        var active = 0
        var peak = 0
        val source = object : SeriesSource {
            override suspend fun loadChapters(seriesId: String): List<MediaItem> {
                active++
                peak = maxOf(peak, active)
                try {
                    delay(100L)
                    if (seriesId == "unavailable") error("Catalog unavailable")
                    return listOf(sampleMedia(site, "$seriesId:2", MediaKind.SERIAL_COMIC))
                } finally {
                    active--
                }
            }
        }
        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(site, "Test Comic", defaultHost = "mangacopy.example", primaryKind = MediaKind.SERIAL_COMIC),
            seriesSource = source,
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = listOf(plugin))
        val repository = harness.subscriptionRepository
        for (seriesId in listOf("first", "second", "third", "unavailable")) {
            repository.followSeries(
                SeriesFollow(site, seriesId, seriesId, "https://mangacopy.example/comic/$seriesId"),
                listOf(sampleMedia(site, "$seriesId:1", MediaKind.SERIAL_COMIC)),
            )
        }
        val runner = SeriesFollowSyncRunner(repository, harness.siteRegistry, harness.dispatchers)
        val summary = runner.syncAll()

        assertEquals(2, peak)
        assertEquals(4, summary.totalSources)
        assertEquals(3, summary.newlyDiscoveredCount)
        assertEquals(1, summary.failedSourceCount)
        val inbox = repository.observeUnreadInbox().first()
        assertEquals(setOf("first:2", "second:2", "third:2"), inbox.map { it.item.id }.toSet())
        assertTrue(inbox.all { it.sourceKind == InboxSourceKind.SERIES_FOLLOW })
        assertEquals(0, runner.syncAll().newlyDiscoveredCount)
    }

    @Test
    fun `first check establishes baseline with zero unread and second check surfaces new items for tags and saved searches`() = runTest {
        val tagResponses = mutableMapOf<String, List<MediaItem>>(
            "cyberpunk" to listOf(
                sampleMedia(SiteId.R34V, "v1", title = "Cyberpunk Episode 1"),
                sampleMedia(SiteId.R34V, "v2", title = "Cyberpunk Episode 2"),
            ),
            "mecha" to listOf(
                sampleMedia(SiteId.R34V, "m1", title = "Mecha Base"),
            ),
        )
        val r34vPlugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.R34V,
                displayName = "Rule34Video",
                shortName = "R34V",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "rule34video.com",
            ),
            searchHandler = { request ->
                val q = request.query.orEmpty()
                FeedPage(items = tagResponses[q].orEmpty())
            },
        )
        val harness = LibraryTestHarness(
            dispatcher = mainRule.dispatcher,
            localRootDir = tempFolder.newFolder("sub1"),
            plugins = listOf(r34vPlugin),
        )

        harness.subscriptionRepository.subscribe(
            TagSubscription(
                siteId = SiteId.R34V,
                slug = "cyberpunk",
                label = "赛博朋克",
                url = "https://rule34video.com/tags/cyberpunk/",
                scope = SearchScope.TAG,
            ),
        )
        harness.subscriptionRepository.saveSavedSearch(
            SavedSearch(
                id = "ss-mecha",
                name = "机甲追踪",
                query = "mecha",
                siteIds = listOf(SiteId.R34V),
                createdAt = harness.nowMs,
            ),
        )

        val vm = SubscriptionsViewModel(
            initialSiteId = null,
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
        )

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            // First check -> establishes baseline (all recorded items marked read, 0 unread)
            vm.refreshAllUpdates()
            advanceUntilIdle()
            val afterBaseline = expectMostRecentItem()
            assertEquals(3, afterBaseline.totalInboxCount)
            assertEquals(0, afterBaseline.unreadCount)
            assertEquals(2, afterBaseline.refreshProgress.baselinedSourceCount)

            // The next refresh contains both old and new items.
            harness.nowMs += 60_000L
            tagResponses["cyberpunk"] = listOf(
                sampleMedia(SiteId.R34V, "v3", title = "Cyberpunk Episode 3"),
                sampleMedia(SiteId.R34V, "v2", title = "Cyberpunk Episode 2"),
            )
            tagResponses["mecha"] = listOf(
                sampleMedia(SiteId.R34V, "m2", title = "Mecha Sequel"),
                sampleMedia(SiteId.R34V, "m1", title = "Mecha Base"),
            )

            // Second check -> only v3 and m2 appear as unread!
            vm.refreshAllUpdates()
            advanceUntilIdle()
            val afterSecond = expectMostRecentItem()
            assertEquals(2, afterSecond.unreadCount)
            assertEquals(1, afterSecond.unreadTagCount)
            assertEquals(1, afterSecond.unreadSavedSearchCount)

            // Unread filter + source filter
            vm.setInboxUnreadOnly(true)
            advanceUntilIdle()
            assertEquals(setOf("v3", "m2"), expectMostRecentItem().inboxItems.map { it.item.id }.toSet())

            vm.selectInboxSourceFilter(InboxSourceFilter.SAVED_SEARCH)
            advanceUntilIdle()
            val savedOnly = expectMostRecentItem()
            assertEquals(listOf("m2"), savedOnly.inboxItems.map { it.item.id })

            // Mark single read + mark all read
            val savedEntryId = savedOnly.inboxItems.single().id
            vm.markRead(savedEntryId)
            advanceUntilIdle()
            assertEquals(1, expectMostRecentItem().unreadCount)

            vm.selectInboxSourceFilter(InboxSourceFilter.ALL)
            advanceUntilIdle()
            vm.markAllRead()
            advanceUntilIdle()
            val afterMarkAll = expectMostRecentItem()
            assertEquals(0, afterMarkAll.unreadCount)
            assertEquals(0, afterMarkAll.inboxItems.size)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `concurrent refresh caps parallelism at 3`() = runTest {
        val inFlight = AtomicInteger(0)
        val maxObserved = AtomicInteger(0)

        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.NHENTAI,
                displayName = "nHentai",
                shortName = "nHentai",
                primaryKind = MediaKind.COMIC,
                defaultHost = "nhentai.net",
            ),
            searchHandler = { request ->
                val current = inFlight.incrementAndGet()
                maxObserved.accumulateAndGet(current, ::maxOf)
                try {
                    delay(40L)
                    FeedPage(items = listOf(sampleMedia(SiteId.NHENTAI, "item-${request.query}", MediaKind.COMIC)))
                } finally {
                    inFlight.decrementAndGet()
                }
            },
        )
        val harness = LibraryTestHarness(
            dispatcher = mainRule.dispatcher,
            localRootDir = tempFolder.newFolder("sub2"),
            plugins = listOf(plugin),
        )

        val slugs = listOf("tag1", "tag2", "tag3", "tag4", "tag5", "tag6")
        slugs.forEach { slug ->
            harness.subscriptionRepository.subscribe(
                TagSubscription(
                    siteId = SiteId.NHENTAI,
                    slug = slug,
                    label = slug,
                    url = "https://nhentai.net/tag/$slug/",
                ),
            )
        }

        val vm = SubscriptionsViewModel(
            initialSiteId = SiteId.NHENTAI,
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
        )

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            // Trigger 6 concurrent refreshes and verify Semaphore(3) never allows > 3 simultaneous calls
            vm.refreshTagUpdates()
            advanceUntilIdle()
            assertTrue("Expected max concurrency <= 3, saw ${maxObserved.get()}", maxObserved.get() <= 3)
            assertTrue("Expected concurrent execution >= 2, saw ${maxObserved.get()}", maxObserved.get() >= 2)
            val afterRefresh = expectMostRecentItem()
            assertEquals(6, afterRefresh.aggregatedTagFeed.size)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saved search refresh only sends exclusions for a supported single site scope`() = runTest {
        val requests = mutableListOf<FeedRequest>()
        val primary = SiteId.R34V
        val secondary = SiteId.IWARA
        val plugins = listOf(primary, secondary).map { siteId ->
            FakeLibrarySitePlugin(
                descriptor = SiteDescriptor(siteId, siteId.value, primaryKind = MediaKind.VIDEO, defaultHost = "fixture.test"),
                feedHandler = { error("The saved searches should use native search") },
                searchHandler = { request ->
                    requests += request
                    FeedPage(items = emptyList())
                },
                nativeExcludeScopes = setOf(SearchScope.ALL),
            )
        }
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = plugins)
        val filters = AdvancedSearchFilters(includeTags = listOf("included"), excludeTags = listOf("structured"))
        val searches = listOf(
            SavedSearch("native", "Native", query = "-\"inline tag\"", siteIds = listOf(primary), filters = filters),
            SavedSearch("cross", "Cross-site", query = "term -inline", siteIds = listOf(primary, secondary), filters = filters),
            SavedSearch(
                "unsupported", "Unsupported scope", query = "term -inline", scope = SearchScope.TAG,
                siteIds = listOf(primary), filters = filters,
            ),
        )
        searches.forEach { harness.subscriptionRepository.saveSavedSearch(it) }
        val runner = SubscriptionSyncRunner(
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
        )

        val summary = runner.syncAll(includeTags = false)

        assertEquals(3, summary.baselinedSourceCount)
        assertEquals(4, requests.size)
        val native = requests.single { it.query == null }
        assertEquals(primary to SearchScope.ALL, native.siteId to native.scope)
        assertEquals(filters.copy(excludeTags = listOf("structured", "inline tag")), native.advancedFilters)
        val otherRequests = requests.filter { it.query == "term" }
        assertEquals(
            setOf(primary to SearchScope.ALL, secondary to SearchScope.ALL, primary to SearchScope.TAG),
            otherRequests.map { it.siteId to it.scope }.toSet(),
        )
        assertTrue(otherRequests.all { it.advancedFilters == filters.copy(excludeTags = emptyList()) })
    }

    @Test
    fun `creates single multi and all logical subscription groups with derived coverage`() = runTest {
        val harness = LibraryTestHarness(
            dispatcher = mainRule.dispatcher,
            localRootDir = tempFolder.newFolder("sub-groups-create"),
            plugins = eligibleSubscriptionPlugins(),
        )
        val vm = createViewModel(harness)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertEquals(3, initial.onlineTagSearchSites.size)

            vm.createSubscriptionGroup(
                slug = "solo",
                label = "单站标签",
                coverage = SubscriptionCoverage.SINGLE,
                selectedSiteIds = setOf(SiteId.R34V),
            )
            advanceUntilIdle()
            val afterSingle = expectMostRecentItem().subscriptionGroups.single { it.slug == "solo" }
            assertEquals(SubscriptionCoverage.SINGLE, afterSingle.coverage)
            assertEquals(1, afterSingle.siteCount)
            assertEquals(setOf(SiteId.R34V), afterSingle.siteIds)
            assertEquals("单站标签", afterSingle.label)

            vm.createSubscriptionGroup(
                slug = "multi",
                label = "多站标签",
                coverage = SubscriptionCoverage.MULTI,
                selectedSiteIds = setOf(SiteId.R34V, SiteId.NHENTAI),
            )
            advanceUntilIdle()
            val afterMulti = expectMostRecentItem().subscriptionGroups.single { it.slug == "multi" }
            assertEquals(SubscriptionCoverage.MULTI, afterMulti.coverage)
            assertEquals(2, afterMulti.siteCount)
            assertEquals(setOf(SiteId.R34V, SiteId.NHENTAI), afterMulti.siteIds)

            harness.subscriptionRepository.upsertInboxItems(
                listOf(tagInboxEntry(tagSourceId(SiteId.R34V, "multi"), SiteId.R34V, "multi-unread")),
            )
            advanceUntilIdle()
            val multiWithUnread = expectMostRecentItem().subscriptionGroups.single { it.slug == "multi" }
            assertEquals(1, multiWithUnread.unreadCount)

            vm.createSubscriptionGroup(
                slug = "all",
                label = "全站标签",
                coverage = SubscriptionCoverage.ALL,
                selectedSiteIds = emptySet(),
            )
            advanceUntilIdle()
            val afterAll = expectMostRecentItem().subscriptionGroups.single { it.slug == "all" }
            assertEquals(SubscriptionCoverage.ALL, afterAll.coverage)
            assertEquals(3, afterAll.siteCount)
            assertEquals(
                setOf(SiteId.R34V, SiteId.NHENTAI, SiteId.EVERIA),
                afterAll.siteIds,
            )
            assertEquals("全站标签", afterAll.label)

            val rows = harness.subscriptionRepository.observeAllSubscriptions().first()
            assertEquals(1, rows.count { it.slug == "solo" })
            assertEquals(2, rows.count { it.slug == "multi" })
            assertEquals(3, rows.count { it.slug == "all" })

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `updates single multi and all subscription groups by adding target sites and removing stale sites`() = runTest {
        val harness = LibraryTestHarness(
            dispatcher = mainRule.dispatcher,
            localRootDir = tempFolder.newFolder("sub-groups-update"),
            plugins = eligibleSubscriptionPlugins() + nonEligibleSubscriptionPlugin(),
        )
        val vm = createViewModel(harness)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            // SINGLE -> SINGLE move, rename, and inbox cleanup
            vm.createSubscriptionGroup(
                slug = "solo",
                label = "旧单站",
                coverage = SubscriptionCoverage.SINGLE,
                selectedSiteIds = setOf(SiteId.R34V),
            )
            advanceUntilIdle()
            val soloGroup = expectMostRecentItem().subscriptionGroups.single { it.slug == "solo" }
            harness.subscriptionRepository.upsertInboxItems(
                listOf(tagInboxEntry(tagSourceId(SiteId.R34V, "solo"), SiteId.R34V, "solo-old")),
            )
            advanceUntilIdle()
            vm.updateSubscriptionGroup(
                group = soloGroup,
                label = "新单站",
                coverage = SubscriptionCoverage.SINGLE,
                selectedSiteIds = setOf(SiteId.NHENTAI),
            )
            advanceUntilIdle()
            val soloUpdated = expectMostRecentItem().subscriptionGroups.single { it.slug == "solo" }
            assertEquals(SubscriptionCoverage.SINGLE, soloUpdated.coverage)
            assertEquals(setOf(SiteId.NHENTAI), soloUpdated.siteIds)
            assertEquals("新单站", soloUpdated.label)
            assertTrue(
                harness.subscriptionRepository.observeInbox().first().none {
                    it.sourceId == tagSourceId(SiteId.R34V, "solo")
                },
            )

            // MULTI -> MULTI swap: remove R34V, keep NHENTAI, add EVERIA, rename all
            vm.createSubscriptionGroup(
                slug = "multi",
                label = "旧多站",
                coverage = SubscriptionCoverage.MULTI,
                selectedSiteIds = setOf(SiteId.R34V, SiteId.NHENTAI),
            )
            advanceUntilIdle()
            val multiGroup = expectMostRecentItem().subscriptionGroups.single { it.slug == "multi" }
            harness.subscriptionRepository.upsertInboxItems(
                listOf(tagInboxEntry(tagSourceId(SiteId.R34V, "multi"), SiteId.R34V, "multi-old")),
            )
            advanceUntilIdle()
            vm.updateSubscriptionGroup(
                group = multiGroup,
                label = "新多站",
                coverage = SubscriptionCoverage.MULTI,
                selectedSiteIds = setOf(SiteId.NHENTAI, SiteId.EVERIA),
            )
            advanceUntilIdle()
            val multiUpdated = expectMostRecentItem().subscriptionGroups.single { it.slug == "multi" }
            assertEquals(SubscriptionCoverage.MULTI, multiUpdated.coverage)
            assertEquals(setOf(SiteId.NHENTAI, SiteId.EVERIA), multiUpdated.siteIds)
            assertEquals("新多站", multiUpdated.label)
            assertTrue(
                harness.subscriptionRepository.observeInbox().first().none {
                    it.sourceId == tagSourceId(SiteId.R34V, "multi")
                },
            )

            // ALL -> adds every online TAG site and removes the non-eligible manual row
            harness.subscriptionRepository.subscribe(
                TagSubscription(
                    siteId = SiteId.R34V,
                    slug = "expand",
                    label = "旧全站",
                    url = "https://rule34video.com",
                    scope = SearchScope.TAG,
                ),
            )
            harness.subscriptionRepository.subscribe(
                TagSubscription(
                    siteId = SiteId.NHENTAI,
                    slug = "expand",
                    label = "旧全站",
                    url = "https://nhentai.net",
                    scope = SearchScope.TAG,
                ),
            )
            harness.subscriptionRepository.subscribe(
                TagSubscription(
                    siteId = SiteId.EVERIA,
                    slug = "expand",
                    label = "旧全站",
                    url = "https://everia.club",
                    scope = SearchScope.TAG,
                ),
            )
            advanceUntilIdle()
            val expandGroup = expectMostRecentItem().subscriptionGroups.single { it.slug == "expand" }
            advanceUntilIdle()
            vm.updateSubscriptionGroup(
                group = expandGroup,
                label = "新全站",
                coverage = SubscriptionCoverage.ALL,
                selectedSiteIds = emptySet(),
            )
            advanceUntilIdle()
            val expandUpdated = expectMostRecentItem().subscriptionGroups.single { it.slug == "expand" }
            assertEquals(SubscriptionCoverage.ALL, expandUpdated.coverage)
            assertEquals(setOf(SiteId.R34V, SiteId.NHENTAI, SiteId.EVERIA), expandUpdated.siteIds)
            assertEquals("新全站", expandUpdated.label)
            val expandRows = harness.subscriptionRepository.observeAllSubscriptions().first()
                .filter { it.slug == "expand" }
            assertTrue(expandRows.all { it.label == "新全站" })

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `deletes single multi and all logical subscription groups and clears their inbox rows`() = runTest {
        val harness = LibraryTestHarness(
            dispatcher = mainRule.dispatcher,
            localRootDir = tempFolder.newFolder("sub-groups-delete"),
            plugins = eligibleSubscriptionPlugins(),
        )
        val vm = createViewModel(harness)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            vm.createSubscriptionGroup(
                slug = "del-solo",
                label = "删除单站",
                coverage = SubscriptionCoverage.SINGLE,
                selectedSiteIds = setOf(SiteId.R34V),
            )
            vm.createSubscriptionGroup(
                slug = "del-multi",
                label = "删除多站",
                coverage = SubscriptionCoverage.MULTI,
                selectedSiteIds = setOf(SiteId.R34V, SiteId.NHENTAI),
            )
            vm.createSubscriptionGroup(
                slug = "del-all",
                label = "删除全站",
                coverage = SubscriptionCoverage.ALL,
                selectedSiteIds = emptySet(),
            )
            advanceUntilIdle()
            val groups = expectMostRecentItem().subscriptionGroups
            harness.subscriptionRepository.upsertInboxItems(
                listOf(
                    tagInboxEntry(tagSourceId(SiteId.R34V, "del-solo"), SiteId.R34V, "del-solo-item"),
                    tagInboxEntry(tagSourceId(SiteId.R34V, "del-multi"), SiteId.R34V, "del-multi-r34"),
                    tagInboxEntry(tagSourceId(SiteId.NHENTAI, "del-multi"), SiteId.NHENTAI, "del-multi-nh"),
                    tagInboxEntry(tagSourceId(SiteId.R34V, "del-all"), SiteId.R34V, "del-all-r34"),
                    tagInboxEntry(tagSourceId(SiteId.NHENTAI, "del-all"), SiteId.NHENTAI, "del-all-nh"),
                    tagInboxEntry(tagSourceId(SiteId.EVERIA, "del-all"), SiteId.EVERIA, "del-all-ev"),
                ),
            )
            advanceUntilIdle()

            val solo = groups.single { it.slug == "del-solo" }
            val soloSource = tagSourceId(SiteId.R34V, "del-solo")
            vm.deleteSubscriptionGroup(solo)
            advanceUntilIdle()
            assertTrue(
                harness.subscriptionRepository.observeAllSubscriptions().first()
                    .none { it.slug == "del-solo" },
            )
            assertTrue(
                harness.subscriptionRepository.observeInbox().first()
                    .none { it.sourceId == soloSource },
            )

            val multi = groups.single { it.slug == "del-multi" }
            val multiSources = setOf(
                tagSourceId(SiteId.R34V, "del-multi"),
                tagSourceId(SiteId.NHENTAI, "del-multi"),
            )
            vm.deleteSubscriptionGroup(multi)
            advanceUntilIdle()
            assertTrue(
                harness.subscriptionRepository.observeAllSubscriptions().first()
                    .none { it.slug == "del-multi" },
            )
            assertTrue(
                harness.subscriptionRepository.observeInbox().first()
                    .none { it.sourceId in multiSources },
            )

            val all = groups.single { it.slug == "del-all" }
            val allSources = setOf(
                tagSourceId(SiteId.R34V, "del-all"),
                tagSourceId(SiteId.NHENTAI, "del-all"),
                tagSourceId(SiteId.EVERIA, "del-all"),
            )
            vm.deleteSubscriptionGroup(all)
            advanceUntilIdle()
            assertTrue(
                harness.subscriptionRepository.observeAllSubscriptions().first()
                    .none { it.slug == "del-all" },
            )
            assertTrue(
                harness.subscriptionRepository.observeInbox().first()
                    .none { it.sourceId in allSources },
            )

            val afterDeletes = expectMostRecentItem()
            assertTrue(afterDeletes.subscriptionGroups.isEmpty())
            assertTrue(afterDeletes.aggregatedTagFeed.isEmpty())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `checking a logical group refreshes every per-site source and establishes one shared baseline`() = runTest {
        val harness = LibraryTestHarness(
            dispatcher = mainRule.dispatcher,
            localRootDir = tempFolder.newFolder("sub-groups-check"),
            plugins = eligibleSubscriptionPlugins(
                r34vItems = listOf(sampleMedia(SiteId.R34V, "group-r34")),
                nhentaiItems = listOf(sampleMedia(SiteId.NHENTAI, "group-nh", MediaKind.COMIC)),
            ),
        )
        val vm = createViewModel(harness)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            vm.createSubscriptionGroup(
                slug = "group-check",
                label = "整组检查",
                coverage = SubscriptionCoverage.MULTI,
                selectedSiteIds = setOf(SiteId.R34V, SiteId.NHENTAI),
            )
            advanceUntilIdle()
            val group = expectMostRecentItem().subscriptionGroups.single { it.slug == "group-check" }

            vm.checkSubscriptionGroup(group)
            advanceUntilIdle()
            val afterCheck = expectMostRecentItem()
            assertEquals(2, afterCheck.totalInboxCount)
            assertEquals(0, afterCheck.unreadTagCount)
            assertTrue(afterCheck.message.orEmpty().contains("建立基线"))
            assertTrue(afterCheck.checkingSourceIds.isEmpty())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun staleRouteCannotEstablishATagBaselineOrWriteTheInbox() = runTest {
        val route = MutableStateFlow(0L)
        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(SiteId.R34V, "Video", primaryKind = MediaKind.VIDEO, defaultHost = "video.test"),
            searchHandler = {
                route.value++
                FeedPage(listOf(sampleMedia(SiteId.R34V, "late")))
            },
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = listOf(plugin))
        val repo = harness.subscriptionRepository
        val tag = TagSubscription(siteId = plugin.id, slug = "term", label = "Term", url = "", scope = SearchScope.TAG)
        repo.subscribe(tag)
        val runner = SubscriptionSyncRunner(
            repo, harness.preferencesRepository, harness.siteRegistry, harness.dispatchers,
            seriesFollowRunner = SeriesFollowSyncRunner(repo, harness.siteRegistry, harness.dispatchers, routeEpoch = route),
        )
        assertTrue(runner.syncSingleTag(tag).skipped)
        assertEquals(1L, route.value)
        assertNull(repo.observeAllSubscriptions().first().single().lastCheckedAt)
        val source = SubscriptionSyncRunner.subscriptionSourceId(tag)
        assertTrue(repo.observeInboxBySource(InboxSourceKind.TAG_SUBSCRIPTION, source).first().isEmpty())
    }

    @Test
    fun savedSearchRechecksEarlierSitesBeforeWriting() = runTest {
        val sessions = InMemorySiteSessionStore()
        val previous = eligibleSubscriptionPlugin(
            SiteId.R34V, "Video", MediaKind.VIDEO, "video.test", listOf(sampleMedia(SiteId.R34V, "late")),
        )
        val current = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(SiteId.NHENTAI, "Comic", primaryKind = MediaKind.COMIC, defaultHost = "comic.test"),
            searchHandler = {
                sessions.saveCookies(previous.id, mapOf("session" to "changed"))
                FeedPage(listOf(sampleMedia(SiteId.NHENTAI, "current", MediaKind.COMIC)))
            },
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = listOf(previous, current))
        val repo = harness.subscriptionRepository
        val saved = repo.saveSavedSearch(SavedSearch("saved", "Search", query = "term", siteIds = listOf(previous.id, current.id)))
        val runner = SubscriptionSyncRunner(
            repo, harness.preferencesRepository, harness.siteRegistry, harness.dispatchers,
            seriesFollowRunner = SeriesFollowSyncRunner(repo, harness.siteRegistry, harness.dispatchers, sessionStore = sessions),
        )
        runner.syncAll()
        val entries = repo.observeInboxBySource(InboxSourceKind.SAVED_SEARCH, saved.id).first()
        assertEquals(listOf("current"), entries.map { it.item.id })
    }

    @Test
    fun savedSearchRecordsSiteFailureAndKeepsSuccessfulResults() = runTest {
        val item = sampleMedia(SiteId.R34V, "available")
        val healthy = eligibleSubscriptionPlugin(SiteId.R34V, "Video", MediaKind.VIDEO, "video.test", listOf(item))
        val unavailable = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(SiteId.NHENTAI, "Comic", primaryKind = MediaKind.COMIC, defaultHost = "comic.test"),
            searchHandler = { throw java.io.IOException("private query details") },
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = listOf(unavailable, healthy))
        val saved = harness.subscriptionRepository.saveSavedSearch(
            SavedSearch("saved", "Search", query = "term", siteIds = listOf(unavailable.id, healthy.id)),
        )
        val runner = SubscriptionSyncRunner(
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
        )
        runner.syncAll()
        val entries = harness.subscriptionRepository.observeInboxBySource(InboxSourceKind.SAVED_SEARCH, saved.id).first()
        assertEquals(listOf(item.compositeKey), entries.map { it.item.compositeKey })
        val warning = RavenLog.errors().last { it.tag == "SubscriptionSync" }
        assertEquals("Saved search failed for one site (IOException)", warning.message)
        assertNull(warning.throwable)
    }

    @Test
    fun `SubscriptionSyncRunner tracks empty initial baseline and shared state across refreshes`() = runTest {
        val feed = mutableListOf<MediaItem>()
        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.R34V,
                displayName = "Rule34Video",
                shortName = "R34V",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "rule34video.com",
            ),
            searchHandler = { FeedPage(items = feed.toList()) },
        )
        val harness = LibraryTestHarness(
            dispatcher = mainRule.dispatcher,
            localRootDir = tempFolder.newFolder("sub-empty-baseline"),
            plugins = listOf(plugin),
        )
        harness.subscriptionRepository.subscribe(
            TagSubscription(
                siteId = SiteId.R34V,
                slug = "rare_tag",
                label = "稀有标签",
                url = "",
                scope = SearchScope.TAG,
            ),
        )
        val runner = SubscriptionSyncRunner(
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
        )

        // First check returns empty feed -> still marks baseline cleanly without unread items
        val firstPass = runner.syncAll()
        assertEquals(1, firstPass.baselinedSourceCount)
        assertEquals(0, firstPass.newlyDiscoveredCount)

        // Second check after cadence window sees new item -> discovers 1 unread entry
        harness.nowMs += 24L * 60L * 60L * 1000L
        feed += sampleMedia(SiteId.R34V, "new-1", title = "Fresh Hit")
        val secondPass = runner.syncAll()
        assertEquals(0, secondPass.baselinedSourceCount)
        assertEquals(1, secondPass.newlyDiscoveredCount)
    }

    @Test
    fun `inbox search matches title site and source while mark all read only touches visible unread`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("sub-inbox-filter"))
        harness.subscriptionRepository.upsertInboxItems(
            listOf(
                UpdateInboxItem(
                    id = "tag-alpha",
                    sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
                    sourceId = "r34v:cyberpunk",
                    sourceLabel = "赛博朋克",
                    item = sampleMedia(SiteId.R34V, "v-alpha", title = "Cyberpunk Alpha"),
                    discoveredAt = 100L,
                ),
                UpdateInboxItem(
                    id = "tag-beta",
                    sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
                    sourceId = "r34v:mecha",
                    sourceLabel = "机甲",
                    item = sampleMedia(SiteId.R34V, "v-beta", title = "Mecha Beta"),
                    discoveredAt = 200L,
                ),
                UpdateInboxItem(
                    id = "search-gamma",
                    sourceKind = InboxSourceKind.SAVED_SEARCH,
                    sourceId = "ss-artbook",
                    sourceLabel = "画册追踪",
                    item = sampleMedia(SiteId.NHENTAI, "c-gamma", MediaKind.COMIC, title = "Artbook Gamma"),
                    discoveredAt = 300L,
                ),
            ),
        )
        val vm = SubscriptionsViewModel(
            initialSiteId = null,
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
        )

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            assertEquals(3, expectMostRecentItem().unreadCount)

            // Search by title
            vm.updateInboxSearchQuery("mecha")
            advanceUntilIdle()
            assertEquals(listOf("v-beta"), expectMostRecentItem().inboxItems.map { it.item.id })

            // Search by source label
            vm.updateInboxSearchQuery("画册")
            advanceUntilIdle()
            assertEquals(listOf("c-gamma"), expectMostRecentItem().inboxItems.map { it.item.id })

            // Search by site display name / id
            vm.updateInboxSearchQuery("nhentai")
            advanceUntilIdle()
            assertEquals(listOf("c-gamma"), expectMostRecentItem().inboxItems.map { it.item.id })

            // Scoped mark-all-read only marks the filtered entry, leaving other unread items intact
            vm.markAllRead()
            advanceUntilIdle()
            val afterScopedRead = expectMostRecentItem()
            assertEquals(2, afterScopedRead.unreadCount)
            assertTrue(afterScopedRead.inboxItems.single().isRead)
            val persisted = harness.subscriptionRepository.observeInbox().first().associateBy { it.id }
            assertEquals(false, persisted.getValue("tag-alpha").isRead)
            assertEquals(false, persisted.getValue("tag-beta").isRead)
            assertEquals(true, persisted.getValue("search-gamma").isRead)

            // Source filter + unread-only share the same filtered result set
            vm.updateInboxSearchQuery("")
            vm.setInboxUnreadOnly(true)
            vm.selectInboxSourceFilter(InboxSourceFilter.TAG_SUBSCRIPTION)
            advanceUntilIdle()
            val unreadTags = expectMostRecentItem()
            assertEquals(setOf("v-alpha", "v-beta"), unreadTags.inboxItems.map { it.item.id }.toSet())

            vm.markAllRead()
            advanceUntilIdle()
            val afterAllRead = expectMostRecentItem()
            assertEquals(0, afterAllRead.unreadCount)
            assertEquals(0, afterAllRead.inboxItems.size)

            // No visible unread -> no-op without a new message
            vm.clearMessage()
            advanceUntilIdle()
            vm.markAllRead()
            advanceUntilIdle()
            assertEquals(null, expectMostRecentItem().message)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun createViewModel(
        harness: LibraryTestHarness,
        initialSiteId: SiteId? = null,
    ): SubscriptionsViewModel = SubscriptionsViewModel(
        initialSiteId = initialSiteId,
        subscriptionRepository = harness.subscriptionRepository,
        preferencesRepository = harness.preferencesRepository,
        siteRegistry = harness.siteRegistry,
        dispatchers = harness.dispatchers,
        clockMs = harness.clock,
    )
    @Test
    fun `invalid group selections keep the editor open with an inline error`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("sub-editor-error"))
        val vm = createViewModel(harness)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            vm.createSubscriptionGroup(
                slug = "needs-two",
                label = "多站",
                coverage = SubscriptionCoverage.MULTI,
                selectedSiteIds = setOf(SiteId.R34V),
            )
            advanceUntilIdle()
            val rejected = expectMostRecentItem()
            assertFalse("保存中不应阻塞用户再次编辑", rejected.isSavingGroup)
            assertNotNull(rejected.groupSaveError)
            assertEquals(0, rejected.groupSaveToken)

            vm.createSubscriptionGroup(
                slug = "needs-two",
                label = "多站",
                coverage = SubscriptionCoverage.MULTI,
                selectedSiteIds = setOf(SiteId.R34V, SiteId.NHENTAI),
            )
            advanceUntilIdle()
            val saved = expectMostRecentItem()
            assertNull(saved.groupSaveError)
            assertTrue("保存成功后应发出完成信号", saved.groupSaveToken > 0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `refresh failure releases busy state and can retry`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("sub-refresh-fail"))
        var shouldFail = true
        val runner = object : SubscriptionSyncRunner(
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
        ) {
            override suspend fun syncAll(
                includeTags: Boolean,
                includeSavedSearches: Boolean,
                includeSeries: Boolean,
                siteFilter: SiteId?,
                onSourceStarted: (String) -> Unit,
                onSourceFinished: (String, SourceCheckOutcome) -> Unit,
                forceRefresh: Boolean,
            ): SubscriptionSyncSummary {
                if (shouldFail) throw IllegalStateException("offline")
                return SubscriptionSyncSummary()
            }
        }
        harness.subscriptionRepository.subscribe(
            TagSubscription(siteId = SiteId.R34V, slug = "test", label = "测试", url = "https://rule34video.com/tags/test/")
        )
        val vm = SubscriptionsViewModel(
            initialSiteId = null,
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            syncRunner = runner,
            clockMs = harness.clock,
        )

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            vm.refreshAllUpdates()
            advanceUntilIdle()
            val failed = expectMostRecentItem()
            assertFalse(failed.refreshProgress.isRefreshing)
            assertTrue(failed.checkingSourceIds.isEmpty())
            assertTrue(failed.message.orEmpty().contains("检查更新失败"))

            shouldFail = false
            vm.refreshAllUpdates()
            advanceUntilIdle()
            val recovered = expectMostRecentItem()
            assertFalse(recovered.refreshProgress.isRefreshing)
            assertTrue(recovered.checkingSourceIds.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `persistent baseline survives fresh SubscriptionSyncRunner instance after empty first sync`() = runTest {
        val feed = mutableListOf<MediaItem>()
        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.R34V,
                displayName = "Rule34Video",
                shortName = "R34V",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "rule34video.com",
            ),
            searchHandler = { FeedPage(items = feed.toList()) },
        )
        val harness = LibraryTestHarness(
            dispatcher = mainRule.dispatcher,
            localRootDir = tempFolder.newFolder("sub-persistent-baseline"),
            plugins = listOf(plugin),
        )
        harness.subscriptionRepository.subscribe(
            TagSubscription(
                siteId = SiteId.R34V,
                slug = "fresh_tag",
                label = "新标签",
                url = "",
                scope = SearchScope.TAG,
            ),
        )

        val firstRunner = SubscriptionSyncRunner(
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
        )
        val pass1 = firstRunner.syncAll(forceRefresh = true)
        assertEquals(1, pass1.baselinedSourceCount)
        assertEquals(0, pass1.newlyDiscoveredCount)

        // Simulate app restart with a brand new runner instance (empty memory)
        harness.nowMs += 24L * 60L * 60L * 1000L
        feed += sampleMedia(SiteId.R34V, "post-restart-1", title = "After Restart Hit")
        val restartedRunner = SubscriptionSyncRunner(
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
        )
        val pass2 = restartedRunner.syncAll(forceRefresh = true)
        assertEquals(0, pass2.baselinedSourceCount)
        assertEquals(1, pass2.newlyDiscoveredCount)
        assertEquals(1, harness.subscriptionRepository.observeUnreadInbox().first().size)
    }

    @Test
    fun `smart update cadence skips not-due and unread sources in background sync while manual forceRefresh runs all`() = runTest {
        var tagCalls = 0
        var seriesCalls = 0
        val tagItems = mutableListOf(sampleMedia(SiteId.R34V, "v1", title = "V1"))
        val r34vPlugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.R34V,
                displayName = "Rule34Video",
                shortName = "R34V",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "rule34video.com",
            ),
            searchHandler = {
                tagCalls += 1
                FeedPage(items = tagItems.toList())
            },
        )
        val seriesChapters = mutableListOf(sampleMedia(SiteId.MANGACOPY, "ser:1", MediaKind.SERIAL_COMIC))
        val mangaPlugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.MANGACOPY,
                displayName = "MangaCopy",
                shortName = "MangaCopy",
                primaryKind = MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.example",
            ),
            seriesSource = object : SeriesSource {
                override suspend fun loadChapters(seriesId: String): List<MediaItem> {
                    seriesCalls += 1
                    return seriesChapters.toList()
                }
            },
        )
        val harness = LibraryTestHarness(
            dispatcher = mainRule.dispatcher,
            localRootDir = tempFolder.newFolder("sub-smart-cadence"),
            plugins = listOf(r34vPlugin, mangaPlugin),
        )
        harness.subscriptionRepository.subscribe(
            TagSubscription(
                siteId = SiteId.R34V,
                slug = "smart",
                label = "智能节奏",
                url = "",
                scope = SearchScope.TAG,
            ),
        )
        harness.subscriptionRepository.followSeries(
            SeriesFollow(
                siteId = SiteId.MANGACOPY,
                seriesId = "ser-ongoing",
                title = "连载作品",
                url = "https://mangacopy.example/comic/ser-ongoing",
            ),
            chapters = seriesChapters,
        )
        harness.subscriptionRepository.followSeries(
            SeriesFollow(
                siteId = SiteId.MANGACOPY,
                seriesId = "ser-done",
                title = "已完结作品 [完结]",
                url = "https://mangacopy.example/comic/ser-done",
            ),
            chapters = seriesChapters,
        )

        val seriesRunner = SeriesFollowSyncRunner(
            subscriptionRepository = harness.subscriptionRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
        )
        val runner = SubscriptionSyncRunner(
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
            seriesFollowRunner = seriesRunner,
        )

        // First background pass establishes baseline & schedules nextCheckAfterMs; completed series is skipped
        val firstSummary = runner.syncAll(includeSeries = true, forceRefresh = false)
        assertEquals(1, tagCalls)
        assertEquals(1, seriesCalls)
        assertEquals(1, firstSummary.skippedSourceCount)

        // Immediate second background pass skips both due to nextCheckAfterMs window (and completed series)
        harness.nowMs += 60_000L
        val skippedSummary = runner.syncAll(includeSeries = true, forceRefresh = false)
        assertEquals(1, tagCalls)
        assertEquals(1, seriesCalls)
        assertTrue(skippedSummary.skippedSourceCount >= 3)

        // Manual refresh (forceRefresh = true) bypasses smart skip and checks everything
        tagItems.add(0, sampleMedia(SiteId.R34V, "v2", title = "V2"))
        val forcedSummary = runner.syncAll(includeSeries = true, forceRefresh = true)
        assertEquals(2, tagCalls)
        assertEquals(3, seriesCalls)
        assertEquals(0, forcedSummary.skippedSourceCount)
        assertEquals(1, forcedSummary.newlyDiscoveredCount)

        // Even after advancing far past nextCheckAfterMs, unread inbox item skips tag source in background sync
        harness.nowMs += 10L * 24L * 60L * 60L * 1000L
        val skippedForUnread = runner.syncAll(includeSavedSearches = false, includeSeries = false, forceRefresh = false)
        assertEquals(2, tagCalls)
        assertEquals(1, skippedForUnread.skippedSourceCount)
    }

    @Test
    fun `SubscriptionsViewModel respects PrivateLibraryAccess visibility and deletes saved searches`() = runTest {
        val harness = LibraryTestHarness(
            dispatcher = mainRule.dispatcher,
            localRootDir = tempFolder.newFolder("sub-private-saved"),
            plugins = eligibleSubscriptionPlugins(),
        )
        val privateDao = InMemoryPrivateLibraryDao()
        val privateAccess = com.raven.app.core.database.PrivateLibraryAccess(
            settings = harness.settingsDataStore,
            dao = privateDao,
            scope = backgroundScope,
        )
        harness.preferencesRepository.sites.setSiteHidden(SiteId.NHENTAI, true)
        harness.subscriptionRepository.subscribe(
            TagSubscription(siteId = SiteId.R34V, slug = "pub", label = "公开", url = ""),
        )
        harness.subscriptionRepository.subscribe(
            TagSubscription(siteId = SiteId.NHENTAI, slug = "priv", label = "私密", url = ""),
        )
        harness.subscriptionRepository.upsertInboxItems(
            listOf(
                tagInboxEntry(tagSourceId(SiteId.R34V, "pub"), SiteId.R34V, "pub-1"),
                tagInboxEntry(tagSourceId(SiteId.NHENTAI, "priv"), SiteId.NHENTAI, "priv-1"),
            ),
        )
        val saved = SavedSearch(
            id = "ss-del",
            name = "待删除搜索",
            query = "3d",
            siteIds = listOf(SiteId.R34V),
            createdAt = 1L,
        )
        harness.subscriptionRepository.saveSavedSearch(saved)

        val vm = SubscriptionsViewModel(
            initialSiteId = null,
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
            privateLibrary = privateAccess,
        )

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val locked = expectMostRecentItem()
            assertEquals(listOf("pub"), locked.subscriptionGroups.map { it.slug })
            assertEquals(listOf("pub-1"), locked.inboxItems.map { it.item.id })
            assertEquals(1, locked.savedSearches.size)

            vm.deleteSavedSearch(saved)
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().savedSearches.isEmpty())

            privateAccess.unlock()
            advanceUntilIdle()
            val unlocked = expectMostRecentItem()
            assertEquals(setOf("pub", "priv"), unlocked.subscriptionGroups.map { it.slug }.toSet())
            assertEquals(setOf("pub-1", "priv-1"), unlocked.inboxItems.map { it.item.id }.toSet())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `subscription group labels normalize tag display text and keep name scopes verbatim`() {
        val tag = TagSubscription(SiteId.ASMR100, "同性愛者", "同性愛者", "", SearchScope.TAG)
        val author = TagSubscription(SiteId.ASMR100, "writer", "作者名稱", "", SearchScope.AUTHOR)
        val groups = deriveSubscriptionGroups(listOf(tag, author), emptyList(), setOf(SiteId.ASMR100))

        val byScope = groups.associate { it.scope to it.label }
        assertEquals("同性爱者", byScope[SearchScope.TAG])
        assertEquals("作者名稱", byScope[SearchScope.AUTHOR])
        assertEquals("同性爱者", subscriptionDisplayLabel(tag))
        assertEquals("作者名稱", subscriptionDisplayLabel(author))
        assertEquals("同性愛者", tag.slug)

        val blank = TagSubscription(SiteId.ASMR100, "#同性愛者", "", "", SearchScope.TAG)
        val fallback = deriveSubscriptionGroups(listOf(blank), emptyList(), setOf(SiteId.ASMR100)).single()
        assertEquals("同性爱者", fallback.label)
        assertEquals("#同性愛者", blank.slug)
    }

    @Test
    fun `inbox source labels normalize historical tag entries and keep other kinds raw`() {
        val tagEntry = tagInboxEntry(tagSourceId(SiteId.ASMR100, "同性愛者"), SiteId.ASMR100, "item-1")
            .copy(sourceLabel = "同性愛者")
        val authorEntry = tagInboxEntry(tagSourceId(SiteId.ASMR100, "writer", SearchScope.AUTHOR), SiteId.ASMR100, "item-2")
            .copy(sourceLabel = "作者名稱")
        val savedEntry = tagInboxEntry(tagSourceId(SiteId.ASMR100, "search"), SiteId.ASMR100, "item-3")
            .copy(sourceKind = InboxSourceKind.SAVED_SEARCH, sourceLabel = "搜尋")

        assertEquals("同性爱者", inboxEntryWithDisplayLabel(tagEntry).sourceLabel)
        assertEquals("作者名稱", inboxEntryWithDisplayLabel(authorEntry).sourceLabel)
        assertEquals("搜尋", inboxEntryWithDisplayLabel(savedEntry).sourceLabel)
    }
}

private fun tagSourceId(
    siteId: SiteId,
    slug: String,
    scope: SearchScope = SearchScope.TAG,
): String = "${siteId.value}:${scope.name}:$slug"

private fun tagInboxEntry(
    sourceId: String,
    siteId: SiteId,
    itemId: String,
): UpdateInboxItem = UpdateInboxItem(
    id = "entry-$sourceId-$itemId",
    sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
    sourceId = sourceId,
    sourceLabel = "标签",
    item = sampleMedia(
        siteId = siteId,
        id = itemId,
        kind = when (siteId) {
            SiteId.NHENTAI -> MediaKind.COMIC
            SiteId.EVERIA -> MediaKind.PHOTO
            else -> MediaKind.VIDEO
        },
        title = "Update $itemId",
    ),
    discoveredAt = 1L,
)

private fun eligibleSubscriptionPlugins(
    r34vItems: List<MediaItem> = emptyList(),
    nhentaiItems: List<MediaItem> = emptyList(),
    everiaItems: List<MediaItem> = emptyList(),
): List<SitePlugin> = listOf(
    eligibleSubscriptionPlugin(
        siteId = SiteId.R34V,
        displayName = "Rule34Video",
        kind = MediaKind.VIDEO,
        host = "rule34video.com",
        items = r34vItems,
    ),
    eligibleSubscriptionPlugin(
        siteId = SiteId.NHENTAI,
        displayName = "nHentai",
        kind = MediaKind.COMIC,
        host = "nhentai.net",
        items = nhentaiItems,
    ),
    eligibleSubscriptionPlugin(
        siteId = SiteId.EVERIA,
        displayName = "Everia",
        kind = MediaKind.PHOTO,
        host = "everia.club",
        items = everiaItems,
    ),
)

private fun eligibleSubscriptionPlugin(
    siteId: SiteId,
    displayName: String,
    kind: MediaKind,
    host: String,
    items: List<MediaItem> = emptyList(),
): SitePlugin = FakeLibrarySitePlugin(
    descriptor = SiteDescriptor(
        id = siteId,
        displayName = displayName,
        shortName = displayName,
        primaryKind = kind,
        defaultHost = host,
        searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
    ),
    searchHandler = { FeedPage(items = items) },
)

private fun nonEligibleSubscriptionPlugin(): SitePlugin = FakeLibrarySitePlugin(
    descriptor = SiteDescriptor(
        id = SiteId.COSBLAY,
        displayName = "CosBlay",
        primaryKind = MediaKind.PHOTO,
        defaultHost = "cosblay.com",
    ),
)

