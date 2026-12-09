package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreBrowseKindsTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun videoScopeFallsBackToPhotoForEmbeddedVideoOnlySiteAndKeepsDualFeedSite() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val withVideo = SiteSectionSpec("video-cosplayyy", "含视频写真", mediaKind = MediaKind.PHOTO)
            val iwaraPhoto = SiteSectionSpec("latest-images", "最新图库", mediaKind = MediaKind.PHOTO)
            val iwaraVideo = SiteSectionSpec("latest", "最新上传", mediaKind = MediaKind.VIDEO)
            val cosplaytele = dualMediaPlugin(SiteId.COSPLAYTELE, MediaKind.PHOTO, withVideo)
            val iwara = dualMediaPlugin(SiteId.IWARA, MediaKind.VIDEO, iwaraVideo, iwaraPhoto)
            harness.preferencesRepository.sites.selectDiscoveryScope(DiscoveryScope(SiteId.COSPLAYTELE, MediaKind.VIDEO))
            val vm = viewModel(harness, cosplaytele, iwara)

            vm.uiState.test {
                advanceUntilIdle()
                val restored = expectMostRecentItem()
                assertEquals(SiteId.COSPLAYTELE, restored.activeSite?.id)
                assertEquals(MediaKind.PHOTO, restored.effectiveMediaKind)
                assertEquals(listOf(withVideo), restored.availableSections)

                vm.selectSection(withVideo)
                advanceUntilIdle()
                assertEquals(withVideo.id, cosplaytele.feedRequests.single().section)

                vm.selectKind(MediaKind.VIDEO)
                advanceUntilIdle()
                val video = expectMostRecentItem()
                assertEquals(SiteId.IWARA, video.activeSite?.id)
                assertEquals(listOf(iwaraVideo), video.availableSections)

                vm.selectKind(MediaKind.PHOTO)
                advanceUntilIdle()
                val photo = expectMostRecentItem()
                assertEquals(SiteId.IWARA, photo.activeSite?.id)
                assertEquals(listOf(iwaraPhoto), photo.availableSections)
            }
        }

    @Test
    fun dateEmptyCountExcludesWrongMediaAndTracksActualDateRejections() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(SiteId.HANIME1, "Fixture", "Fixture", MediaKind.VIDEO, defaultHost = "fixture.invalid"),
                feedHandler = {
                    val items = listOf(
                        sampleMediaItem(SiteId.HANIME1, "photo", MediaKind.PHOTO, dateLabel = "2025-02-01"),
                        sampleMediaItem(SiteId.HANIME1, "video", MediaKind.VIDEO, dateLabel = "2024-01-02"),
                    )
                    FeedPage(items = items, nextPage = 2, hasMore = true)
                },
            )
            val vm = viewModel(harness, plugin)

            vm.uiState.test {
                advanceUntilIdle()
                vm.openResults()
                advanceUntilIdle()
                val unfiltered = expectMostRecentItem()
                assertEquals(listOf("video"), unfiltered.items.map { it.id })
                assertEquals(0, unfiltered.filteredOutCount)

                vm.setDateRange("2025-01-01", null)
                advanceUntilIdle()
                val filtered = expectMostRecentItem()
                assertTrue(filtered.items.isEmpty())
                assertTrue(filtered.hasMore)
                assertEquals(1, filtered.filteredOutCount)
            }
        }

    @Test
    fun numberedArchiveSkipsPagesFilteredOutBySiteWhileAnotherPageIsAvailable() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    SiteId.XXCOSPLAY, "Fixture", primaryKind = MediaKind.PHOTO, defaultHost = "fixture.invalid",
                ),
                feedHandler = { request ->
                    if (request.page == 1) {
                        FeedPage(items = emptyList(), nextPage = 2, hasMore = true)
                    } else {
                        FeedPage(items = listOf(sampleMediaItem(SiteId.XXCOSPLAY, "album", MediaKind.PHOTO)))
                    }
                },
            )
            val vm = viewModel(harness, plugin)

            vm.uiState.test {
                advanceUntilIdle()
                vm.openResults()
                advanceUntilIdle()

                assertEquals(listOf(1, 2), plugin.feedRequests.map { it.page })
                assertEquals(listOf("album"), expectMostRecentItem().items.map { it.id })
            }
        }

    private fun viewModel(harness: BrowseTestHarness, vararg plugins: FakeSitePlugin) = ExploreViewModel(
        siteRegistry = SiteRegistry(plugins.toList()),
        preferencesRepository = harness.preferencesRepository,
        historyRepository = harness.historyRepository,
        shelfRepository = harness.shelfRepository,
        dispatchers = harness.dispatchers,
    )

    private fun dualMediaPlugin(id: SiteId, kind: MediaKind, vararg sections: SiteSectionSpec) = FakeSitePlugin(
        descriptor = SiteDescriptor(
            id = id,
            displayName = id.value,
            primaryKind = kind,
            supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO),
            defaultHost = "${id.value}.invalid",
            sections = sections.toList(),
        ),
        feedHandler = { FeedPage(emptyList()) },
    )
}
