package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryActionsTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private suspend fun harness(name: String): Pair<LibraryTestHarness, HistoryViewModel> {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(name))
        harness.historyRepository.saveReadingProgress(
            ReadingProgress(
                siteId = SiteId.NHENTAI,
                mediaId = "c1",
                url = "https://nhentai.net/g/c1/",
                title = "Comic One",
                kind = MediaKind.COMIC,
                currentPage = 4,
                totalPages = 20,
                updatedAt = 1_000L,
            ),
        )
        harness.historyRepository.saveWatchProgress(
            WatchProgress(
                siteId = SiteId.R34V,
                mediaId = "v1",
                url = "https://rule34video.com/video/v1/",
                title = "Video One",
                positionMs = 1_000L,
                durationMs = 4_000L,
                updatedAt = 2_000L,
                completed = false,
            ),
        )
        val viewModel = HistoryViewModel(
            historyRepository = harness.historyRepository,
            shelfRepository = harness.shelfRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
        )
        return harness to viewModel
    }

    @Test
    fun `search site filter and selection actions reshape the history list`() = runTest {
        val (_, viewModel) = harness("hist_actions_select")

        viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().totalCount)

            viewModel.updateSearchQuery("comic")
            advanceUntilIdle()
            assertEquals(listOf("Comic One"), expectMostRecentItem().entries.map { it.title })

            viewModel.updateSearchQuery("")
            viewModel.selectSiteFilter(SiteId.R34V)
            advanceUntilIdle()
            assertEquals(listOf("Video One"), expectMostRecentItem().entries.map { it.title })

            viewModel.selectSiteFilter(null)
            viewModel.selectMediaFilter(LibraryMediaFilter.VIDEO)
            advanceUntilIdle()
            assertEquals(listOf("Video One"), expectMostRecentItem().entries.map { it.title })

            viewModel.selectMediaFilter(LibraryMediaFilter.ALL)
            viewModel.selectCompletionFilter(ShelfCompletionFilter.UNCOMPLETED)
            advanceUntilIdle()
            val restored = expectMostRecentItem()
            assertEquals(2, restored.entries.size)

            val entry = restored.entries.first()
            viewModel.toggleSelectionMode()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.selectionMode)
            viewModel.toggleSelectEntry(entry)
            advanceUntilIdle()
            assertEquals(setOf(entry.compositeKey), expectMostRecentItem().selectedKeys)

            viewModel.toggleSelectEntry(entry)
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().selectedKeys.isEmpty())

            viewModel.selectAllVisible()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().selectedKeys.size)

            viewModel.clearSelection()
            advanceUntilIdle()
            val cleared = expectMostRecentItem()
            assertFalse(cleared.selectionMode)
            assertTrue(cleared.selectedKeys.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `history entries join existing and new shelves`() = runTest {
        val (harness, viewModel) = harness("hist_actions_shelf")
        val shelf = harness.shelfRepository.createShelf("历史整理")

        viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val entries = expectMostRecentItem().entries

            viewModel.addEntriesToShelf(shelf.id, entries)
            advanceUntilIdle()
            assertEquals(2, harness.shelfRepository.observeShelfItems(shelf.id).first().size)
            assertEquals("已将 2 项加入片单", expectMostRecentItem().message)

            viewModel.addEntriesToShelf(shelf.id, entries)
            advanceUntilIdle()
            assertEquals("所选作品已在目标片单中", expectMostRecentItem().message)

            viewModel.addEntriesToShelf(shelf.id, emptyList())
            advanceUntilIdle()
            assertEquals(2, harness.shelfRepository.observeShelfItems(shelf.id).first().size)

            val shelvesBefore = harness.shelfRepository.observeShelvesWithSummary().first().size
            viewModel.createShelfAndAddEntries("新历史片单", entries)
            advanceUntilIdle()
            assertEquals("已创建「新历史片单」并加入 2 项作品", expectMostRecentItem().message)
            assertEquals(shelvesBefore + 1, harness.shelfRepository.observeShelvesWithSummary().first().size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `removing the selection and clearing history report their counts and scope`() = runTest {
        val (harness, viewModel) = harness("hist_actions_remove")

        viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()

            viewModel.selectAllVisible()
            advanceUntilIdle()
            viewModel.removeSelected()
            advanceUntilIdle()
            val removed = expectMostRecentItem()
            assertEquals("已移除 2 条历史记录", removed.message)
            assertTrue(removed.entries.isEmpty())

            viewModel.clearMessage()
            advanceUntilIdle()
            assertNull(expectMostRecentItem().message)

            viewModel.clearHistory(SiteId.R34V)
            advanceUntilIdle()
            assertEquals("已清空 R34V 当前可见的历史记录", expectMostRecentItem().message)

            viewModel.clearHistory()
            advanceUntilIdle()
            assertEquals("已清空当前可见的观看与阅读历史", expectMostRecentItem().message)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(0, harness.historyRepository.observeReadingHistory().first().size)
    }

    @Test
    fun `undo keeps the captured entry until its token is dismissed or restored`() = runTest {
        val (_, viewModel) = harness("hist_actions_undo")

        viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()

            val entry = expectMostRecentItem().entries.first { it.workId == "c1" }
            viewModel.removeEntry(entry)
            advanceUntilIdle()
            val afterRemove = expectMostRecentItem()
            assertTrue(afterRemove.undoAvailable)
            assertEquals(1, afterRemove.entries.size)

            viewModel.dismissUndo(expectedToken = afterRemove.undoToken - 1)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.undoAvailable)

            viewModel.dismissUndo()
            advanceUntilIdle()
            val dismissed = expectMostRecentItem()
            assertFalse(dismissed.undoAvailable)

            val remaining = dismissed.entries.first { it.workId == "v1" }
            viewModel.removeEntry(remaining)
            advanceUntilIdle()
            viewModel.undoLastRemoval()
            advanceUntilIdle()
            val restored = expectMostRecentItem()
            assertEquals("已恢复刚才删除的历史记录", restored.message)
            assertFalse(restored.undoAvailable)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `resetFilters restores all active search media completion and site filters`() = runTest {
        val (_, viewModel) = harness("hist_actions_reset")
        val actions = historyScreenActions(viewModel)

        viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().entries.size)

            actions.filters.updateSearchQuery("none-such-title")
            actions.filters.selectMediaFilter(LibraryMediaFilter.AUDIO)
            actions.filters.selectCompletionFilter(ShelfCompletionFilter.COMPLETED)
            actions.filters.selectSiteFilter(SiteId.R34V)
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().entries.isEmpty())

            actions.filters.resetFilters()
            advanceUntilIdle()
            val resetState = expectMostRecentItem()
            assertEquals(2, resetState.entries.size)
            assertEquals("", resetState.searchQuery)
            assertEquals(LibraryMediaFilter.ALL, resetState.mediaFilter)
            assertEquals(ShelfCompletionFilter.ALL, resetState.completionFilter)
            assertNull(resetState.siteFilter)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
