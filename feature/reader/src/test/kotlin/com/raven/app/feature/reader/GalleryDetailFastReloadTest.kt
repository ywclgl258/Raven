package com.raven.app.feature.reader

import com.raven.app.core.media.reader.CachedGalleryDetailSnapshot
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.reader.novel.NovelChapterCache
import com.raven.app.feature.reader.novel.NovelDetailCachePolicy
import com.raven.app.feature.reader.novel.NovelDetailViewModel
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class GalleryDetailFastReloadTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildGalleryVm(
        harness: ReaderTestHarness,
        item: MediaItem,
        pageLoader: ReaderPageLoader,
        plugins: List<SitePlugin> = listOf(FakeGallerySitePlugin(sampleSiteDescriptor(item.siteId, primaryKind = item.kind))),
    ): GalleryDetailViewModel = GalleryDetailViewModel(
        route = RavenRoute.GalleryDetail(siteId = item.siteId.value, mediaId = item.id, url = item.url),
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
    )

    @Test
    fun `fresh cached gallery detail and serial chapters render immediately without network calls`() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val serialSite = SiteId.of("copymanga")
        val base = sampleGalleryDetail(serialSite, mediaId = "manga-1", pageCount = 12, kind = MediaKind.SERIAL_COMIC)
        val detail = base.copy(chaptersUrl = "${base.item.url}#chapters")
        var detailNetworkLoads = 0
        var chapterNetworkLoads = 0
        var similarNetworkLoads = 0
        val basePlugin = FakeGallerySitePlugin(sampleSiteDescriptor(serialSite, primaryKind = MediaKind.SERIAL_COMIC))
        val plugin = object : SitePlugin by basePlugin {
            override val feedSource = object : FeedSource {
                override suspend fun loadHome(language: ComicLanguage) = HomeFeed(siteId = serialSite)
                override suspend fun loadFeed(request: FeedRequest): FeedPage {
                    if (request.section == "chapters") {
                        chapterNetworkLoads++
                        return FeedPage(
                            items = listOf(
                                MediaItem(serialSite, "manga-1:ch1", "${detail.item.url}/ch1", MediaKind.SERIAL_COMIC, "第1话"),
                            ),
                        )
                    }
                    similarNetworkLoads++
                    return FeedPage(items = emptyList())
                }
            }
        }
        val baseLoader = FakeReaderPageLoader(
            detailLoader = { _, _, _, _ ->
                detailNetworkLoads++
                OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", isComplete = false)
            },
        )
        val cachingLoader = object : ReaderPageLoader by baseLoader {
            override suspend fun peekCachedDetail(siteId: SiteId, mediaId: String, url: String) =
                CachedGalleryDetailSnapshot(
                    snapshot = OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", isComplete = false),
                    isFresh = true,
                )
        }

        val vm1 = buildGalleryVm(harness, detail.item, cachingLoader, listOf(plugin))
        advanceUntilIdle()
        assertEquals(detail, vm1.uiState.value.detail)
        assertFalse(vm1.uiState.value.isLoading)
        assertEquals(0, detailNetworkLoads)
        assertEquals(1, chapterNetworkLoads)
        assertEquals(1, vm1.uiState.value.chapters.size)

        assertEquals("Hidden related shelves must not start optional queries", 0, similarNetworkLoads)
        vm1.loadSimilarWorks()
        assertTrue("Visible shelves must fetch candidates", similarNetworkLoads > 0)
        val baselineSimilarLoads = similarNetworkLoads
        vm1.loadSimilarWorks()
        assertEquals(baselineSimilarLoads, similarNetworkLoads)
        val vm2 = buildGalleryVm(harness, detail.item, cachingLoader, listOf(plugin))
        advanceUntilIdle()
        vm2.loadSimilarWorks()
        assertEquals(0, detailNetworkLoads)
        assertEquals(1, chapterNetworkLoads)
        assertEquals(baselineSimilarLoads, similarNetworkLoads)
        assertEquals(1, vm2.uiState.value.chapters.size)

        // Explicit chapter refresh bypasses the chapter cache.
        vm2.refreshChapters()
        advanceUntilIdle()
        assertEquals(2, chapterNetworkLoads)
    }

    @Test
    fun unreadableSnapshotFallsBackToSource() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val detail = sampleGalleryDetail(SiteId.NHENTAI, mediaId = "corrupt", pageCount = 3)
        val base = FakeReaderPageLoader(detailLoader = { _, _, _, _ ->
            OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", isComplete = false)
        })
        val loader = object : ReaderPageLoader by base {
            override suspend fun peekCachedDetail(siteId: SiteId, mediaId: String, url: String): Nothing =
                throw IOException("unreadable")
        }
        val vm = buildGalleryVm(harness, detail.item, loader)
        advanceUntilIdle()
        assertEquals(detail, vm.uiState.value.detail)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `stale cached gallery detail renders on frame one and silently SWR updates in background`() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val cachedDetail = sampleGalleryDetail(SiteId.NHENTAI, mediaId = "book-9", pageCount = 10).copy(description = "缓存简介")
        val updatedDetail = cachedDetail.copy(description = "最新简介", pageCount = 14)
        val releaseRemote = CompletableDeferred<Unit>()
        val baseLoader = FakeReaderPageLoader(
            detailLoader = { _, _, _, _ ->
                releaseRemote.await()
                OfflineGallerySnapshot(updatedDetail, emptyList(), emptyList(), "", isComplete = false)
            },
        )
        val swrLoader = object : ReaderPageLoader by baseLoader {
            override suspend fun peekCachedDetail(siteId: SiteId, mediaId: String, url: String) =
                CachedGalleryDetailSnapshot(
                    snapshot = OfflineGallerySnapshot(cachedDetail, emptyList(), emptyList(), "", isComplete = false),
                    isFresh = false,
                )
        }

        val vm = buildGalleryVm(harness, cachedDetail.item, swrLoader)
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        assertEquals("缓存简介", vm.uiState.value.detail?.description)

        releaseRemote.complete(Unit)
        advanceUntilIdle()
        assertEquals("最新简介", vm.uiState.value.detail?.description)
        assertEquals(14, vm.uiState.value.detail?.pageCount)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `novel detail reloads instantly from cache and preserves lazy volumes across cold SWR`() = runTest(mainDispatcherRule.dispatcher) {
        val cacheDir = tempFolder.newFolder()
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        var nowMs = 1_000_000L
        var detailFetches = 0
        var volumeFetches = 0
        var statusLabel = "连载中"
        val bookUrl = "https://example.test/book/101"
        val source = object : NovelSource {
            override suspend fun loadNovelDetail(url: String): NovelDetail {
                detailFetches++
                return NovelDetail(
                    item = MediaItem(SiteId.COPYNOVEL, "101", bookUrl, MediaKind.NOVEL, "测试轻小说"),
                    statusLabel = statusLabel,
                    volumes = listOf(NovelVolume(title = "第一卷", id = "v1", detailUrl = "$bookUrl/v1", lazyChapters = true)),
                )
            }

            override suspend fun loadVolumeChapters(volumeUrl: String): List<NovelChapterRef> {
                volumeFetches++
                return listOf(NovelChapterRef("c1", "第一章", "$volumeUrl/c1"))
            }

            override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent = error("Unused")
        }
        val plugin = object : SitePlugin {
            override val novelSource = source
            override val descriptor = sampleSiteDescriptor(SiteId.COPYNOVEL, primaryKind = MediaKind.NOVEL)
        }
        val route = RavenRoute.NovelDetail(siteId = SiteId.COPYNOVEL.value, mediaId = "101", url = bookUrl)
        val policy = NovelDetailCachePolicy(preferencesRepository = harness.preferencesRepository, clockMs = { nowMs })
        val sharedCache = NovelChapterCache(cacheDir)

        val vm1 = NovelDetailViewModel(
            route = route, siteRegistry = SiteRegistry(listOf(plugin)),
            favoriteRepository = harness.favoriteRepository, historyRepository = harness.historyRepository,
            novelChapterCache = sharedCache, dispatchers = harness.dispatchers, cachePolicy = policy,
        )
        advanceUntilIdle()
        assertEquals(1, detailFetches)
        assertEquals(1, volumeFetches)
        assertEquals(1, vm1.uiState.value.detail?.volumes?.first()?.chapters?.size)

        // Within 5-min fresh window: 0 detail fetches and 0 lazy-volume fetches.
        nowMs += 60_000L
        val vm2 = NovelDetailViewModel(
            route = route, siteRegistry = SiteRegistry(listOf(plugin)),
            favoriteRepository = harness.favoriteRepository, historyRepository = harness.historyRepository,
            novelChapterCache = sharedCache, dispatchers = harness.dispatchers, cachePolicy = policy,
        )
        advanceUntilIdle()
        assertEquals(1, detailFetches)
        assertEquals(1, volumeFetches)
        assertEquals(1, vm2.uiState.value.detail?.volumes?.first()?.chapters?.size)

        // Cold restart (new NovelChapterCache over same disk dir) after 20 min: instant disk SWR + background update,
        // keeping already-loaded lazy volume chapters intact.
        nowMs += 20L * 60_000L
        statusLabel = "已完结"
        val coldCache = NovelChapterCache(cacheDir)
        val vm3 = NovelDetailViewModel(
            route = route, siteRegistry = SiteRegistry(listOf(plugin)),
            favoriteRepository = harness.favoriteRepository, historyRepository = harness.historyRepository,
            novelChapterCache = coldCache, dispatchers = harness.dispatchers, cachePolicy = policy,
        )
        advanceUntilIdle()
        assertEquals(2, detailFetches)
        assertEquals(1, volumeFetches)
        assertEquals("已完结", vm3.uiState.value.detail?.statusLabel)
        assertEquals(1, vm3.uiState.value.detail?.volumes?.first()?.chapters?.size)

        // Incognito never writes snapshot files to disk and purges any existing snapshot.
        assertTrue(cacheDir.walkTopDown().any { it.isFile })
        harness.settingsDataStore.privacy.setSiteIncognito(SiteId.COPYNOVEL, true)
        val vmIncognito = NovelDetailViewModel(
            route = route, siteRegistry = SiteRegistry(listOf(plugin)),
            favoriteRepository = harness.favoriteRepository, historyRepository = harness.historyRepository,
            novelChapterCache = coldCache, dispatchers = harness.dispatchers, cachePolicy = policy,
        )
        advanceUntilIdle()
        assertFalse(vmIncognito.uiState.value.isLoading)
        assertEquals(3, detailFetches)
        assertTrue(cacheDir.walkTopDown().none { it.isFile })
    }
}
