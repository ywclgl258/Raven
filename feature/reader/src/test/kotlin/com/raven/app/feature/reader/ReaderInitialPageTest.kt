package com.raven.app.feature.reader

import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderInitialPageTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val route = RavenRoute.Reader(SiteId.NHENTAI.value, "comic", "https://example.test/comic")
    private val pages = (1..8).toList()
    private val progress = ReadingProgress(
        siteId = SiteId.NHENTAI,
        mediaId = route.mediaId,
        url = route.url,
        title = "Comic",
        currentPage = 7,
        totalPages = pages.size,
        updatedAt = 100L,
    )

    @Test
    fun explicitFirstPageWinsOverResumeAndLastPagePreference() {
        val selectedPage = route.copy(startPage = 1).startPage
        assertEquals(1, resolveInitialPage(selectedPage, pages, ReaderStartPosition.RESUME, progress))
        assertEquals(1, resolveInitialPage(selectedPage, pages, ReaderStartPosition.LAST, null))
    }

    @Test
    fun omittedStartPageStillUsesSavedProgressOrPreference() {
        assertEquals(7, resolveInitialPage(route.startPage, pages, ReaderStartPosition.RESUME, progress))
        assertEquals(8, resolveInitialPage(route.startPage, pages, ReaderStartPosition.LAST, null))
    }

    @Test
    fun lateViewportReportCannotReplaceANewerStripJump() {
        val harness = ReaderTestHarness(mainDispatcher.dispatcher, tempFolder.newFolder())
        val session = ReaderSession(route, SiteRegistry(emptyList()), harness.playbackQueueStore)
        val jump = ReaderEvent.ScrollToPage(3, chapterId = route.mediaId)
        session.tryEmitEvent(jump)
        val oldRequest = session.stripScrollRequests.value
        session.tryEmitEvent(jump)
        val latestRequest = session.stripScrollRequests.value

        assertFalse(session.acceptStripProgress(oldRequest))
        assertTrue(session.acceptStripProgress(latestRequest))
        assertFalse(session.acceptStripProgress(oldRequest))
        assertFalse(session.acceptStripProgress(null))
    }

    @Test
    fun galleryLoadDistinguishesFirstPageSelectionFromResume() = runTest(mainDispatcher.dispatcher) {
        val detail = sampleGalleryDetail(progress.siteId, mediaId = route.mediaId, pageCount = pages.size)
        val registry = SiteRegistry(
            listOf(FakeGallerySitePlugin(sampleSiteDescriptor(progress.siteId), detailHandler = { detail })),
        )
        val loader = FakeReaderPageLoader(
            detailLoader = { _, _, _, _ -> OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", false) },
        )
        val openRoute = route.copy(url = detail.item.url)
        val launches = listOf(openRoute.copy(startPage = 1) to 1, openRoute to progress.currentPage)
        for ((launch, expectedPage) in launches) {
            val harness = ReaderTestHarness(mainDispatcher.dispatcher, tempFolder.newFolder())
            harness.historyRepository.saveReadingProgress(progress.copy(url = detail.item.url))
            val reader = ReaderViewModel(
                route = launch,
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
            advanceUntilIdle()
            assertEquals(null, reader.uiState.value.errorMessage)
            assertEquals(detail, reader.uiState.value.detail)
            assertEquals(expectedPage, reader.uiState.value.currentPage)
        }
    }
}
