package com.raven.app.feature.reader

import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SerialChapterAccessTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    @get:Rule val tempFolder = TemporaryFolder()

    private fun TestScope.reader(
        harness: ReaderTestHarness,
        detail: GalleryDetail,
        chapters: List<GalleryDetail> = emptyList(),
        snapshots: Map<String, GalleryDetail> = emptyMap(),
    ): ReaderViewModel {
        val item = detail.item
        val descriptor = sampleSiteDescriptor(item.siteId, primaryKind = item.kind)
        return ReaderViewModel(
            route = RavenRoute.Reader(siteId = item.siteId.value, mediaId = item.id, url = item.url),
            dependencies = ReaderViewModelDependencies(
                siteRegistry = SiteRegistry(listOf(FakeGallerySitePlugin(descriptor, detailHandler = { detail }))),
                pageLoader = FakeReaderPageLoader(detailLoader = { _, id, _, _ ->
                    val result = snapshots[id] ?: detail
                    OfflineGallerySnapshot(result, emptyList(), emptyList(), "", false)
                }),
                serialChapterLoader = SerialChapterLoader { _, _ -> chapters.map { it.item } },
                exportGateway = harness.exportGateway,
                historyRepository = harness.historyRepository,
                bookmarkRepository = harness.bookmarkRepository,
                preferencesRepository = harness.preferencesRepository,
                shelfRepository = harness.shelfRepository,
                playbackQueueStore = harness.playbackQueueStore,
                dispatchers = harness.dispatchers,
            ),
            bindings = ReaderViewModelBindings(
                persistenceScope = backgroundScope, clock = harness.clock,
                subscriptionRepository = harness.subscriptionRepository,
            ),
        )
    }

    private fun chapter(index: Int, restricted: Boolean): GalleryDetail {
        val sample = sampleGalleryDetail(SiteId.RELAMANHUA, "work:$index", if (restricted) 0 else 5, MediaKind.SERIAL_COMIC)
        val extra = buildMap {
            put("comicId", "work")
            put("chapterUuid", index.toString())
            if (restricted) {
                put("chapterRestricted", "true")
                put("accessLabel", "本章受限")
            }
        }
        return sample.copy(item = sample.item.copy(extra = extra), chaptersUrl = "https://example.org/work#chapters")
    }

    @Test
    fun linkToRemovedChapterReturnsToItsDirectoryWithoutSavingAPlaceholderPage() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val requested = chapter(1, restricted = false)
        val root = requested.item.copy(id = "parent-comic", url = "https://mangacopy.example/comic/parent",
            extra = mapOf("missingChapterId" to requested.item.id))
        val missing = requested.copy(item = root, pageCount = 0, pages = emptyList())
        val viewModel = reader(harness, requested, snapshots = mapOf(requested.item.id to missing))
        advanceUntilIdle()
        val command = viewModel.pendingCommands.value.single().event as ReaderEvent.OpenDirectory
        assertEquals(root, command.item)
        assertEquals(null, harness.historyRepository.getReadingProgress(requested.item.siteId, requested.item.id))
    }

    @Test
    fun openingRestrictedChapterDoesNotSaveAnArtificialCompletedPage() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val denied = chapter(2, restricted = true)
        val vm = reader(harness, denied)
        advanceUntilIdle()
        assertEquals("本章受限", vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.pageNumbers.isEmpty())
        vm.controllers.progress.flushNow()
        assertNull(harness.historyRepository.getReadingProgress(denied.item.siteId, denied.item.id))
    }

    @Test
    fun knownRestrictionStopsManualAndAutomaticTransitionsAtTheCurrentChapter() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val current = chapter(1, restricted = false)
        val denied = chapter(2, restricted = true)
        val vm = reader(harness, current, listOf(current, denied), mapOf(denied.item.id to denied))
        advanceUntilIdle()
        vm.openNextChapter()
        advanceUntilIdle()
        assertEquals("本章受限", vm.uiState.value.snackbarMessage)
        vm.openChapter(denied.item)
        advanceUntilIdle()
        assertTrue(vm.pendingCommands.value.none { it.event is ReaderEvent.OpenChapter })
        assertNull(harness.historyRepository.getReadingProgress(denied.item.siteId, denied.item.id))
    }

    @Test
    fun restrictionFirstReportedInDetailStopsContinuousAppendWithoutCompletingEitherChapter() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val current = chapter(1, restricted = false)
        val denied = chapter(2, restricted = true)
        val catalog = listOf(current, chapter(2, restricted = false))
        val vm = reader(harness, current, catalog, mapOf(denied.item.id to denied))
        advanceUntilIdle()
        vm.setReadingMode(ReaderMode.STRIP)
        vm.setSmoothStripScroll(true)
        vm.onStripEndReached()
        advanceUntilIdle()
        assertEquals("本章受限", vm.uiState.value.appendNextChapterError)
        assertTrue(vm.uiState.value.appendedChapters.isEmpty())
        assertTrue(vm.pendingCommands.value.none { it.event is ReaderEvent.OpenChapter })
        assertNull(harness.historyRepository.getReadingProgress(denied.item.siteId, denied.item.id))
        assertEquals(false, harness.historyRepository.getReadingProgress(current.item.siteId, current.item.id)?.completed)
    }

    @Test
    fun unmarkedLazyGalleryMayStillResolveItsFirstPage() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val lazy = chapter(1, restricted = false).copy(pages = emptyList(), pageCount = 0)
        val vm = reader(harness, lazy, listOf(lazy))
        advanceUntilIdle()
        assertEquals(listOf(1), vm.uiState.value.pageNumbers)
        assertNull(vm.uiState.value.errorMessage)
    }
}
