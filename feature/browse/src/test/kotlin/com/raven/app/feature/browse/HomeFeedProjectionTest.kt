package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeFeedProjectionTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun standaloneRecommendationsFallBackToOrdinaryCardsOnlyWhenOtherListsAreEmpty() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val site = SiteId.MANGACOPY
        val fallback = sampleMediaItem(site, "fallback", MediaKind.COMIC)
        val latest = sampleMediaItem(site, "latest", MediaKind.COMIC)
        var feed = HomeFeed(
            siteId = site,
            heroItems = listOf(fallback, fallback),
            sections = listOf(FeedSection(id = "empty", title = "Empty", items = emptyList())),
        )
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(site, "Comics", primaryKind = MediaKind.COMIC, defaultHost = "example.org"),
            homeHandler = { feed },
        )
        harness.settingsDataStore.sites.setActiveSiteId(site)
        val vm = HomeViewModel(
            SiteRegistry(listOf(plugin)), harness.preferencesRepository, harness.historyRepository,
            harness.favoriteRepository, harness.shelfRepository, harness.browsePositionRepository, harness.dispatchers,
        )
        vm.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertEquals(listOf(fallback), initial.primaryItems)
            assertFalse(initial.isEmpty)
            assertFalse(initial.hasMore)

            feed = feed.copy(primaryFeedPage = FeedPage(listOf(latest)))
            vm.refresh()
            advanceUntilIdle()
            assertEquals(listOf(latest), expectMostRecentItem().primaryItems)

            feed = feed.copy(
                primaryFeedPage = FeedPage(emptyList()),
                sections = listOf(FeedSection(id = "top", title = "Top", items = listOf(latest), isRanked = true)),
            )
            vm.refresh()
            advanceUntilIdle()
            val ranked = expectMostRecentItem()
            assertTrue(ranked.primaryItems.isEmpty())
            assertEquals(listOf(latest), ranked.sections.single().items)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun progressMapsAreReusedAcrossTwentyShelfChangesAndPagingThenUpdatedIndependently() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val site = SiteId.IWARA
        val video = sampleMediaItem(site, "video")
        val gallery = sampleMediaItem(site, "gallery", MediaKind.PHOTO)
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(site, "Iwara", primaryKind = MediaKind.VIDEO, defaultHost = "example.org"),
            homeHandler = { HomeFeed(siteId = site, primaryFeedPage = FeedPage(listOf(video), nextPage = 2, hasMore = true)) },
            feedHandler = { FeedPage(items = listOf(sampleMediaItem(site, "second"))) },
        )
        val watch = WatchProgress(site, video.id, video.url, video.title, positionMs = 15_000, durationMs = 60_000, updatedAt = 1)
        val reading = ReadingProgress(
            site, gallery.id, gallery.url, gallery.title, kind = MediaKind.PHOTO, currentPage = 1, totalPages = 4, updatedAt = 1,
        )
        harness.settingsDataStore.sites.setActiveSiteId(site)
        harness.historyRepository.saveWatchProgress(watch)
        harness.historyRepository.saveReadingProgress(reading)
        val watchedRow = harness.watchDao.getAll().single()
        val readRow = harness.readingDao.getAll().single()
        harness.watchDao.upsertAll((1 until 5_000).map { watchedRow.copy(mediaId = "watched-$it") })
        harness.readingDao.upsertAll((1 until 5_000).map { readRow.copy(mediaId = "read-$it") })
        val vm = HomeViewModel(
            SiteRegistry(listOf(plugin)), harness.preferencesRepository, harness.historyRepository,
            harness.favoriteRepository, harness.shelfRepository, harness.browsePositionRepository, harness.dispatchers,
        )
        vm.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertEquals(5_000, initial.watchProgressMap.size)
            assertEquals(5_000, initial.readingProgressMap.size)
            assertEquals(0.25f, initial.watchProgressMap[video.id])
            assertEquals(0.25f, initial.readingProgressMap[gallery.id])
            repeat(20) { i ->
                vm.toggleWatchLater(video)
                advanceUntilIdle()
                val next = expectMostRecentItem()
                assertEquals(i % 2 == 0, video.compositeKey in next.watchLaterKeys)
                assertSame(initial.watchProgressMap, next.watchProgressMap)
                assertSame(initial.readingProgressMap, next.readingProgressMap)
            }
            vm.loadNextPage()
            advanceUntilIdle()
            val paged = expectMostRecentItem()
            assertEquals(2, paged.primaryItems.size)
            assertSame(initial.watchProgressMap, paged.watchProgressMap)
            assertSame(initial.readingProgressMap, paged.readingProgressMap)

            harness.historyRepository.saveWatchProgress(watch.copy(positionMs = 30_000, updatedAt = 2))
            advanceUntilIdle()
            val watched = expectMostRecentItem()
            assertEquals(0.5f, watched.watchProgressMap[video.id])
            assertSame(initial.readingProgressMap, watched.readingProgressMap)
            harness.historyRepository.saveReadingProgress(reading.copy(currentPage = 2, updatedAt = 2))
            advanceUntilIdle()
            val read = expectMostRecentItem()
            assertEquals(0.5f, read.readingProgressMap[gallery.id])
            assertSame(watched.watchProgressMap, read.watchProgressMap)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private class CountingTagList(
        private val delegate: List<TagRef>,
        private val counter: AtomicInteger,
    ) : List<TagRef> by delegate {
        override fun iterator(): Iterator<TagRef> {
            counter.incrementAndGet()
            return delegate.iterator()
        }
    }

    @Test
    fun `20 local watch-later and progress updates trigger zero extra tag translations across 200 items`() = runTest {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val tagIterCount = AtomicInteger(0)
        val initialItems = (1..200).map { idx ->
            sampleMediaItem(
                siteId = SiteId.R34V,
                id = "v-$idx",
                kind = MediaKind.VIDEO,
                title = "Video $idx",
                tags = CountingTagList(listOf(TagRef(slug = "blonde", label = "blonde")), tagIterCount),
            )
        }
        val page2Items = (201..205).map { idx ->
            sampleMediaItem(
                siteId = SiteId.R34V,
                id = "v-$idx",
                kind = MediaKind.VIDEO,
                title = "Video $idx",
                tags = CountingTagList(listOf(TagRef(slug = "stockings", label = "stockings")), tagIterCount),
            )
        }
        val videoPlugin = FakeSitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.R34V,
                displayName = "Rule34Video",
                shortName = "R34V",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "rule34video.com",
                capabilities = setOf(SiteCapability.FEED),
            ),
            homeHandler = {
                HomeFeed(
                    siteId = SiteId.R34V,
                    primaryFeedPage = FeedPage(items = initialItems, nextPage = 2, hasMore = true),
                )
            },
            feedHandler = {
                FeedPage(items = page2Items, nextPage = null, hasMore = false)
            },
        )
        val comicPlugin = FakeSitePlugin(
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
                        items = listOf(
                            sampleMediaItem(
                                siteId = SiteId.NHENTAI,
                                id = "c-1",
                                kind = MediaKind.COMIC,
                                title = "Comic 1",
                                tags = listOf(TagRef(slug = "tentacles", label = "tentacles")),
                            ),
                        ),
                    ),
                )
            },
        )

        harness.settingsDataStore.sites.setActiveSiteId(SiteId.R34V)
        val vm = HomeViewModel(
            siteRegistry = SiteRegistry(listOf(videoPlugin, comicPlugin)),
            preferencesRepository = harness.preferencesRepository,
            historyRepository = harness.historyRepository,
            favoriteRepository = harness.favoriteRepository,
            shelfRepository = harness.shelfRepository,
            browsePositionRepository = harness.browsePositionRepository,
            dispatchers = harness.dispatchers,
            dependencies = HomeViewModelDependencies(
                tagDictionary = harness.runtimeDictionary,
                tagDictionaryRepository = harness.tagDictionaryRepository,
            ),
        )

        vm.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertEquals(200, initial.primaryItems.size)
            assertEquals("金发", initial.primaryItems.first().tags.single().label)
            val afterInitialCount = tagIterCount.get()
            assertTrue("Expected initial translation traversals > 0, was $afterInitialCount", afterInitialCount > 0)

            // Alternate 20 local watch-later and watch-progress updates.
            val targetItem = initialItems.first()
            for (step in 1..20) {
                if (step % 2 == 1) {
                    vm.toggleWatchLater(targetItem)
                } else {
                    harness.historyRepository.saveWatchProgress(
                        WatchProgress(
                            siteId = SiteId.R34V,
                            mediaId = targetItem.id,
                            url = targetItem.url,
                            title = targetItem.title,
                            positionMs = step * 1_000L,
                            durationMs = 60_000L,
                            updatedAt = step.toLong(),
                        ),
                    )
                }
                advanceUntilIdle()
                val updated = expectMostRecentItem()
                if (step % 2 == 1) {
                    val expectedSaved = (step % 4) == 1
                    assertEquals(expectedSaved, targetItem.compositeKey in updated.watchLaterKeys)
                } else {
                    assertEquals(step * 1_000L / 60_000f, updated.watchProgressMap[targetItem.id] ?: -1f, 0.001f)
                }
            }
            assertEquals(
                "20 local status updates must trigger 0 extra batch translations",
                afterInitialCount,
                tagIterCount.get(),
            )

            // Custom dictionary translation update increments revision and re-translates.
            harness.tagDictionaryRepository.upsertCustomTranslation("blonde", "自定义金发")
            advanceUntilIdle()
            assertEquals("自定义金发", expectMostRecentItem().primaryItems.first().tags.single().label)

            // Disabling tag translation restores original raw tags.
            harness.settingsDataStore.sites.setTranslateTags(false)
            advanceUntilIdle()
            val rawState = expectMostRecentItem()
            assertFalse(rawState.translateTags)
            assertEquals("blonde", rawState.primaryItems.first().tags.single().label)

            // Re-enable and load next page -> new cards are translated too.
            harness.settingsDataStore.sites.setTranslateTags(true)
            advanceUntilIdle()
            vm.loadNextPage()
            advanceUntilIdle()
            val paged = expectMostRecentItem()
            assertEquals(205, paged.primaryItems.size)
            assertEquals("丝袜", paged.primaryItems.last().tags.single().label)

            // Switching site isolates old R34V cards cleanly.
            vm.selectSite(SiteId.NHENTAI)
            advanceUntilIdle()
            val switched = expectMostRecentItem()
            assertEquals(SiteId.NHENTAI, switched.activeSite?.id)
            assertEquals(listOf("c-1"), switched.primaryItems.map { it.id })
            assertEquals("触手", switched.primaryItems.single().tags.single().label)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
