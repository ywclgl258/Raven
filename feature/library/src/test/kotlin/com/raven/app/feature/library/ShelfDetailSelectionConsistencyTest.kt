package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.repository.ShelfDaos
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Regression coverage for the shelf multi-select batch path: a filter change must trim the
 * selection instead of leaving hidden targets behind, and one batch submission must be exclusive.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShelfDetailSelectionConsistencyTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `filter change trims selection so count matches batch target and hidden rows stay unselected`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("shelf_selection_prune"))
        val shelf = harness.shelfRepository.createShelf(name = "筛选选中一致性")
        harness.shelfRepository.addItems(shelf.id, twoItems(shelf.id))
        val vm = newViewModel(harness, harness.shelfRepository, shelf.id)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            vm.toggleSelectionMode()
            vm.selectAllVisible()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().selectedKeys.size)

            vm.updateSearchQuery("Alpha")
            advanceUntilIdle()
            val filtered = expectMostRecentItem()
            assertEquals(listOf("Alpha"), filtered.visibleEntries.map { it.title })
            // The toolbar count (selectedKeys) and what a batch submit would touch are one list.
            assertEquals(1, filtered.selectedKeys.size)
            assertEquals(filtered.selectedKeys.size, filtered.selectedEntriesForBatch().size)
            assertEquals(listOf("Alpha"), filtered.selectedEntriesForBatch().map { it.title })

            vm.updateSearchQuery("")
            advanceUntilIdle()
            val restored = expectMostRecentItem()
            assertEquals(2, restored.visibleEntries.size)
            // Clearing the filter must not resurrect the row that was hidden while selected.
            assertEquals(1, restored.selectedKeys.size)
            assertEquals(restored.selectedKeys.size, restored.selectedEntriesForBatch().size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `batch removal ignores a reentrant submit while the first submission is still running`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("shelf_batch_guard"))
        val shelf = harness.shelfRepository.createShelf(name = "批量防重入")
        harness.shelfRepository.addItems(shelf.id, twoItems(shelf.id))
        val gatedItems = GatedShelfItemDao(harness.shelfItemDao)
        val gatedRepository = ShelfRepository(
            daos = ShelfDaos(
                shelfDao = harness.shelfDao,
                shelfItemDao = gatedItems,
                smartShelfDao = harness.smartShelfDao,
                watchProgressDao = harness.watchDao,
                readingProgressDao = harness.readingDao,
                favoriteDao = harness.favoriteDao,
                downloadItemDao = harness.downloadDao,
            ),
            transactionRunner = harness.transactionRunner,
            clock = harness.clock,
            dispatchers = harness.dispatchers,
        )
        val vm = newViewModel(harness, gatedRepository, shelf.id)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            vm.toggleSelectionMode()
            vm.selectAllVisible()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().selectedKeys.size)

            vm.removeSelected()
            runCurrent()
            assertEquals(1, gatedItems.deleteCalls)
            vm.removeSelected()
            assertEquals(1, gatedItems.deleteCalls)

            gatedItems.release()
            advanceUntilIdle()
            assertEquals(2, gatedItems.deleteCalls)
            val finished = expectMostRecentItem()
            assertFalse(finished.selectionMode)
            assertTrue(finished.visibleEntries.isEmpty())
            assertEquals("已从片单中移出 2 项作品", finished.message)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun newViewModel(
        harness: LibraryTestHarness,
        shelfRepository: ShelfRepository,
        shelfId: String,
    ) = ShelfDetailViewModel(
        target = ShelfDetailTarget.Custom(shelfId),
        shelfRepository = shelfRepository,
        historyRepository = harness.historyRepository,
        downloadGateway = harness.downloadGateway,
        playbackQueueStore = harness.playbackQueueStore,
        siteRegistry = harness.siteRegistry,
        dispatchers = harness.dispatchers,
        clockMs = harness.clock,
    )

    private fun twoItems(shelfId: String) = listOf(
        ShelfItem(
            shelfId = shelfId,
            siteId = SiteId.EVERIA,
            mediaId = "m1",
            url = "https://everia.club/alpha",
            kind = MediaKind.PHOTO,
            title = "Alpha",
            coverUrl = "https://everia.club/alpha.jpg",
        ),
        ShelfItem(
            shelfId = shelfId,
            siteId = SiteId.NHENTAI,
            mediaId = "m2",
            url = "https://nhentai.net/beta",
            kind = MediaKind.COMIC,
            title = "Beta",
            coverUrl = "https://nhentai.net/beta.jpg",
        ),
    )

    /** Item DAO whose deletes suspend on a gate so a batch submission stays observably in flight. */
    private class GatedShelfItemDao(private val delegate: ShelfItemDao) : ShelfItemDao by delegate {
        private val gate = CompletableDeferred<Unit>()

        var deleteCalls = 0
            private set

        override suspend fun delete(shelfId: String, siteId: String, mediaId: String) {
            deleteCalls++
            gate.await()
            delegate.delete(shelfId, siteId, mediaId)
        }

        fun release() {
            gate.complete(Unit)
        }
    }
}
