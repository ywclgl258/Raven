package com.raven.app.feature.reader

import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class GalleryDetailLoadingTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `forced refresh ignores a late challenge from the replaced load`() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val detail = sampleGalleryDetail(SiteId.NHENTAI)
        val releaseFirstLoad = CompletableDeferred<Unit>()
        var requests = 0
        val pageLoader = FakeReaderPageLoader(
            detailLoader = { _, _, _, _ ->
                if (requests++ == 0) {
                    withContext(NonCancellable) {
                        releaseFirstLoad.await()
                        throw SiteException.Forbidden(isChallenge = true, message = "过期的验证响应")
                    }
                }
                OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", isComplete = false)
            },
        )
        val viewModel = viewModel(harness, detail.item, pageLoader)
        try {
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isLoading)
            viewModel.loadDetail()
            advanceUntilIdle()
            assertEquals(1, requests)

            viewModel.loadDetail(forceRefresh = true)
            advanceUntilIdle()
            assertEquals(detail, viewModel.uiState.value.detail)
            assertFalse(viewModel.uiState.value.isLoading)
        } finally {
            releaseFirstLoad.complete(Unit)
        }
        advanceUntilIdle()

        assertEquals(2, requests)
        assertEquals(detail, viewModel.uiState.value.detail)
        assertFalse(viewModel.uiState.value.challengeRequired)
        assertNull(viewModel.uiState.value.errorMessage)
    }

    @Test
    fun `offline serial detail keeps its saved pages and skips network followups`() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val siteId = SiteId.EXHENTAI
        val sample = sampleGalleryDetail(siteId, mediaId = "offline-work", pageCount = 4, kind = MediaKind.SERIAL_COMIC)
        val detail = sample.copy(chaptersUrl = "${sample.item.url}#chapters")
        val savedPages = listOf(2, 4)
        val sourceRoot = "saved/offline-work"
        val sourceRequests = mutableListOf<FeedRequest>()
        var followRequests = 0
        val unauthenticated = FakeGallerySitePlugin(sampleSiteDescriptor(siteId, requiresAuthGate = true))
        val plugin = object : SitePlugin by unauthenticated {
            override val feedSource = object : FeedSource {
                override suspend fun loadHome(language: ComicLanguage): HomeFeed = HomeFeed(siteId = siteId)
                override suspend fun loadFeed(request: FeedRequest): FeedPage {
                    sourceRequests += request
                    return FeedPage(items = emptyList())
                }
            }
            override val seriesSource = object : SeriesSource {
                override suspend fun loadChapters(seriesId: String): List<MediaItem> {
                    followRequests++
                    return emptyList()
                }
            }
        }
        val offlineRequests = mutableListOf<Boolean>()
        val pageLoader = FakeReaderPageLoader(
            detailLoader = { _, _, _, offlineOnly ->
                offlineRequests += offlineOnly
                OfflineGallerySnapshot(detail, savedPages, emptyList(), sourceRoot, isComplete = false)
            },
        )
        val viewModel = viewModel(harness, detail.item, pageLoader, listOf(plugin), offlineOnly = true)
        advanceUntilIdle()

        viewModel.refreshChapters()
        viewModel.toggleSeriesFollow()
        advanceUntilIdle()

        val loaded = viewModel.uiState.value
        assertEquals(listOf(true), offlineRequests)
        assertEquals(detail, loaded.detail)
        assertEquals(savedPages, loaded.downloadedPages)
        assertEquals(sourceRoot, loaded.sourceRoot)
        assertTrue(loaded.offlineOnly)
        assertTrue(loaded.canOpenOffline)
        assertFalse(loaded.isOfflineComplete)
        assertFalse(loaded.authRequired)
        assertFalse(loaded.seriesFollowSupported)
        assertTrue(sourceRequests.isEmpty())
        assertEquals(0, followRequests)
    }

    private fun viewModel(
        harness: ReaderTestHarness,
        item: MediaItem,
        pageLoader: ReaderPageLoader,
        plugins: List<SitePlugin> = emptyList(),
        offlineOnly: Boolean = false,
    ) = GalleryDetailViewModel(
        route = RavenRoute.GalleryDetail(item.siteId.value, item.id, item.url, offlineOnly = offlineOnly),
        dependencies = GalleryDetailViewModelDependencies(
            siteRegistry = SiteRegistry(plugins),
            pageLoader = pageLoader,
            localLibraryImporter = harness.localLibraryImporter,
            downloadGateway = FakeGalleryDownloadGateway(),
            exportGateway = harness.exportGateway,
            historyRepository = harness.historyRepository,
            favoriteRepository = harness.favoriteRepository,
            shelfRepository = harness.shelfRepository,
            bookmarkRepository = harness.bookmarkRepository,
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            dispatchers = harness.dispatchers,
        ),
        options = GalleryDetailViewModelOptions(
            clock = harness.clock,
        ),
    )
}
