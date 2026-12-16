package com.raven.app.feature.reader

import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderAlbumQueueTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class AlbumFixture(
        val harness: ReaderTestHarness,
        val detail: GalleryDetail,
        val nextItem: MediaItem,
        val session: PlaybackQueueSession,
        val viewModel: ReaderViewModel,
    )

    private suspend fun TestScope.setupAlbumQueue(
        pageHandler: suspend (GalleryDetail, Int) -> LoadedReaderPage,
        startPage: Int = 20,
    ): AlbumFixture {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val baseDetail = sampleGalleryDetail(SiteId.BUONDUA, mediaId = "album-41", pageCount = 41, kind = MediaKind.PHOTO)
        val detail = baseDetail.copy(
            item = baseDetail.item.copy(extra = mapOf("albumBlockSize" to "20")),
            pages = baseDetail.pages.map { it.copy(width = 800, height = 1200) },
        )
        val nextItem = MediaItem(
            siteId = SiteId.BUONDUA,
            id = "album-next",
            url = "https://buondua.example/album-next",
            kind = MediaKind.PHOTO,
            title = "Next Album In Queue",
            pageCount = 20,
        )
        harness.shelfRepository.ensureWatchLaterShelf()
        harness.shelfRepository.addItem(
            Shelf.WATCH_LATER_ID,
            ShelfItem(
                shelfId = Shelf.WATCH_LATER_ID,
                siteId = SiteId.BUONDUA,
                mediaId = detail.item.id,
                url = detail.item.url,
                kind = MediaKind.PHOTO,
                title = detail.item.title,
            ),
        )
        val session = harness.playbackQueueStore.start(
            title = "稍后看",
            shelfId = Shelf.WATCH_LATER_ID,
            items = listOf(detail.item, nextItem),
        )
        val registry = SiteRegistry(
            listOf(FakeGallerySitePlugin(sampleSiteDescriptor(SiteId.BUONDUA), detailHandler = { detail })),
        )
        val loader = FakeReaderPageLoader(
            detailLoader = { _, _, _, _ -> OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", false) },
            pageHandler = { d, pageIndex, _, _ -> pageHandler(d, pageIndex) },
        )
        val viewModel = ReaderViewModel(
            route = RavenRoute.Reader(
                siteId = SiteId.BUONDUA.value,
                mediaId = detail.item.id,
                url = detail.item.url,
                startPage = startPage,
                queueToken = session.token,
            ),
            dependencies = ReaderViewModelDependencies(
                siteRegistry = registry,
                pageLoader = loader,
                exportGateway = harness.exportGateway,
                historyRepository = harness.historyRepository,
                bookmarkRepository = harness.bookmarkRepository,
                preferencesRepository = harness.preferencesRepository,
                shelfRepository = harness.shelfRepository,
                playbackQueueStore = harness.playbackQueueStore,
                dispatchers = harness.dispatchers,
            ),
            bindings = ReaderViewModelBindings(
                persistenceScope = backgroundScope,
                clock = harness.clock,
            ),
        )
        return AlbumFixture(harness, detail, nextItem, session, viewModel)
    }

    private fun loadedPage(detail: GalleryDetail, pageIndex: Int): LoadedReaderPage = LoadedReaderPage(
        page = detail.pages.firstOrNull { it.index == pageIndex } ?: GalleryPage(
            index = pageIndex,
            pageUrl = "${detail.item.url}/p/$pageIndex",
            imageUrl = "https://cdn.example/img/$pageIndex.png",
            width = 800,
            height = 1200,
        ),
        bitmap = null,
        pixelWidth = 800,
        pixelHeight = 1200,
        byteSize = 1024L * 1024L,
        fromCache = false,
    )

    private suspend fun AlbumFixture.isShelfCompleted(): Boolean =
        harness.shelfItemDao.getOne(Shelf.WATCH_LATER_ID, SiteId.BUONDUA.value, detail.item.id)?.completed == true

    private suspend fun AlbumFixture.savedPage(): Int? =
        harness.historyRepository.getReadingProgress(SiteId.BUONDUA, detail.item.id)?.currentPage

    @Test
    fun `final page pending or failing does not complete album until in-place retry succeeds`() =
        runTest(mainDispatcherRule.dispatcher) {
            val gate41 = CompletableDeferred<Unit>()
            var fail41 = true
            val fixture = setupAlbumQueue(pageHandler = { d, page ->
                if (page == 41) {
                    gate41.await()
                    if (fail41) error("final page load failed")
                }
                loadedPage(d, page)
            })
            advanceTimeBy(ReaderViewModel.PROGRESS_SAVE_DEBOUNCE_MS + 100L)
            runCurrent()
            assertEquals(20, fixture.savedPage())
            assertFalse(fixture.isShelfCompleted())

            fixture.viewModel.jumpToPage(41)
            runCurrent()
            advanceTimeBy(ReaderViewModel.PROGRESS_SAVE_DEBOUNCE_MS + 100L)
            runCurrent()
            assertEquals(20, fixture.savedPage())
            assertFalse(fixture.isShelfCompleted())
            assertFalse(fixture.viewModel.uiState.value.showQueueNextCard)

            gate41.complete(Unit)
            advanceUntilIdle()
            assertTrue(41 in fixture.viewModel.uiState.value.bufferState.errors)
            assertEquals(20, fixture.savedPage())
            assertFalse(fixture.isShelfCompleted())
            assertFalse(fixture.viewModel.uiState.value.showQueueNextCard)

            fail41 = false
            fixture.viewModel.retryPage(41)
            advanceUntilIdle()
            assertEquals(41, fixture.savedPage())
            assertTrue(fixture.isShelfCompleted())
            assertTrue(fixture.viewModel.uiState.value.showQueueNextCard)

            fixture.viewModel.dismissQueueNextCard()
            assertFalse(fixture.viewModel.uiState.value.showQueueNextCard)
            fixture.viewModel.retryPage(20)
            advanceUntilIdle()
            assertFalse(fixture.viewModel.uiState.value.showQueueNextCard)
        }

    @Test
    fun `leaving final page, ending queue, or switching book prevents completing original album`() =
        runTest(mainDispatcherRule.dispatcher) {
            val gate41 = CompletableDeferred<Unit>()
            val fixture = setupAlbumQueue(pageHandler = { d, page ->
                if (page == 41) gate41.await()
                loadedPage(d, page)
            })
            advanceTimeBy(ReaderViewModel.PROGRESS_SAVE_DEBOUNCE_MS + 100L)
            runCurrent()

            fixture.viewModel.jumpToPage(41)
            runCurrent()
            fixture.viewModel.jumpToPage(20)
            runCurrent()
            gate41.complete(Unit)
            advanceUntilIdle()
            assertEquals(20, fixture.savedPage())
            assertFalse(fixture.isShelfCompleted())
            assertFalse(fixture.viewModel.uiState.value.showQueueNextCard)

            // End queue before reaching final page
            fixture.viewModel.endQueueSession()
            fixture.viewModel.jumpToPage(41)
            advanceUntilIdle()
            assertFalse(fixture.isShelfCompleted())
            assertFalse(fixture.viewModel.uiState.value.showQueueNextCard)
        }

    @Test
    fun `advancing queue or prefetching final page alone does not complete original album`() =
        runTest(mainDispatcherRule.dispatcher) {
            val gate41 = CompletableDeferred<Unit>()
            val fixture = setupAlbumQueue(pageHandler = { d, page ->
                if (page == 41) gate41.await()
                loadedPage(d, page)
            })
            advanceUntilIdle()

            // Only prefetching page 41 while staying at page 39 must not complete
            fixture.viewModel.jumpToPage(39)
            runCurrent()
            gate41.complete(Unit)
            advanceUntilIdle()
            assertTrue(41 in fixture.viewModel.uiState.value.bufferState.pages)
            assertFalse(fixture.isShelfCompleted())
            assertFalse(fixture.viewModel.uiState.value.showQueueNextCard)

            // Advancing queue away from current book before final page never marks it completed
            fixture.harness.playbackQueueStore.advance(fixture.session.token, SiteId.BUONDUA, fixture.detail.item.id)
            advanceUntilIdle()
            fixture.viewModel.jumpToPage(41)
            advanceUntilIdle()
            assertFalse(fixture.isShelfCompleted())
            assertFalse(fixture.viewModel.uiState.value.showQueueNextCard)
        }

    @Test
    fun `spread mode waits until every page on final sheet is render ready`() =
        runTest(mainDispatcherRule.dispatcher) {
            var fail41 = true
            val gate41 = CompletableDeferred<Unit>()
            val fixture = setupAlbumQueue(pageHandler = { d, page ->
                if (page == 41) {
                    gate41.await()
                    if (fail41) error("sheet tail failed")
                }
                loadedPage(d, page)
            })
            advanceUntilIdle()

            fixture.viewModel.setReadingMode(ReaderMode.SPREAD)
            fixture.viewModel.setCombineCover(false)
            fixture.viewModel.onViewportOrientationChanged(isLandscape = true)
            advanceUntilIdle()

            fixture.viewModel.jumpToPage(40)
            runCurrent()
            assertEquals(listOf(40, 41), fixture.viewModel.uiState.value.currentSheetPages)
            gate41.complete(Unit)
            advanceUntilIdle()

            // Page 40 loaded, page 41 failed -> spread sheet is NOT ready
            assertTrue(40 in fixture.viewModel.uiState.value.bufferState.pages)
            assertTrue(41 in fixture.viewModel.uiState.value.bufferState.errors)
            assertFalse(fixture.isShelfCompleted())
            assertFalse(fixture.viewModel.uiState.value.showQueueNextCard)

            fail41 = false
            fixture.viewModel.retryPage(41)
            advanceUntilIdle()
            assertTrue(fixture.isShelfCompleted())
            assertTrue(fixture.viewModel.uiState.value.showQueueNextCard)
        }
}
