package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.model.LocalMediaMetadata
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
class LocalLibraryActionsTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class Fixture(root: java.io.File, dispatcher: kotlinx.coroutines.test.TestDispatcher) {
        val firstId = "a".repeat(64)
        val secondId = "b".repeat(64)
        val harness = LibraryTestHarness(dispatcher, root)
        val viewModel = LocalLibraryViewModel(
            localLibraryImporter = harness.localLibraryImporter,
            shelfRepository = harness.shelfRepository,
            historyRepository = harness.historyRepository,
            dispatchers = harness.dispatchers,
            favoriteRepository = harness.favoriteRepository,
            bookmarkRepository = harness.bookmarkRepository,
        )
        val actions = localLibraryActions(viewModel)
    }

    private fun fixture(name: String): Fixture {
        val root = tempFolder.newFolder(name)
        seedLocalBook(root, "a".repeat(64), "Alpha Book")
        seedLocalBook(root, "b".repeat(64), "Beta Book")
        return Fixture(root, mainRule.dispatcher)
    }

    @Test
    fun `search kind sort and selection actions reshape the local library state`() = runTest {
        val fixture = fixture("local_actions_selection")
        fixture.viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().totalCount)

            fixture.actions.filters.updateSearchQuery("alpha")
            advanceUntilIdle()
            assertEquals(listOf("Alpha Book"), expectMostRecentItem().books.map { it.title })

            fixture.actions.filters.updateSearchQuery("")
            fixture.actions.filters.selectKindFilter(LocalLibraryKindFilter.VIDEO)
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().books.isEmpty())

            fixture.actions.filters.selectKindFilter(LocalLibraryKindFilter.ALL)
            fixture.actions.filters.selectSort(LocalLibrarySort.TITLE)
            advanceUntilIdle()
            assertEquals(listOf("Alpha Book", "Beta Book"), expectMostRecentItem().books.map { it.title })

            fixture.actions.selection.toggleSelectionMode()
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().selectionMode)

            fixture.actions.selection.toggleSelectBook(fixture.firstId)
            advanceUntilIdle()
            assertEquals(setOf(fixture.firstId), expectMostRecentItem().selectedIds)

            fixture.actions.selection.toggleSelectBook(fixture.firstId)
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().selectedIds.isEmpty())

            fixture.actions.selection.selectRange(emptyList())
            advanceUntilIdle()
            assertTrue(fixture.viewModel.uiState.value.selectedIds.isEmpty())

            fixture.actions.selection.selectRange(listOf(fixture.secondId))
            advanceUntilIdle()
            assertEquals(setOf(fixture.secondId), expectMostRecentItem().selectedIds)

            fixture.actions.selection.selectAllVisible()
            advanceUntilIdle()
            assertEquals(setOf(fixture.firstId, fixture.secondId), expectMostRecentItem().selectedIds)

            fixture.actions.selection.clearSelection()
            advanceUntilIdle()
            val cleared = expectMostRecentItem()
            assertFalse(cleared.selectionMode)
            assertTrue(cleared.selectedIds.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `selected books join an existing shelf and create a new one`() = runTest {
        val fixture = fixture("local_actions_shelf")
        val shelf = fixture.harness.shelfRepository.createShelf("本地片单")

        fixture.viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()

            fixture.actions.selection.selectAllVisible()
            advanceUntilIdle()
            fixture.actions.item.addSelectedToShelf(shelf.id)
            advanceUntilIdle()
            assertEquals(2, fixture.harness.shelfRepository.observeShelfItems(shelf.id).first().size)
            assertEquals("已将 2 项本地内容加入片单", expectMostRecentItem().message)

            fixture.actions.selection.selectAllVisible()
            advanceUntilIdle()
            fixture.actions.item.addSelectedToShelf(shelf.id)
            advanceUntilIdle()
            assertEquals("所选内容已在目标片单中", expectMostRecentItem().message)

            val shelvesBefore = fixture.harness.shelfRepository.observeShelvesWithSummary().first().size
            fixture.actions.selection.selectAllVisible()
            advanceUntilIdle()
            fixture.actions.item.createShelfAndAddSelected("新片单")
            advanceUntilIdle()
            val created = expectMostRecentItem()
            assertEquals("已创建「新片单」并加入 2 项内容", created.message)
            assertEquals(shelvesBefore + 1, fixture.harness.shelfRepository.observeShelvesWithSummary().first().size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `removing books clears the selection and reports the cleanup`() = runTest {
        val fixture = fixture("local_actions_remove")

        fixture.viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()

            fixture.actions.item.removeBook(fixture.firstId)
            advanceUntilIdle()
            val afterSingle = expectMostRecentItem()
            assertEquals(1, afterSingle.totalCount)
            assertEquals("已删除本地内容，并清理关联片单、收藏、书签与历史记录", afterSingle.message)

            fixture.actions.imports.clearMessage()
            advanceUntilIdle()
            assertNull(expectMostRecentItem().message)

            fixture.actions.selection.selectAllVisible()
            advanceUntilIdle()
            fixture.actions.item.removeSelectedBooks()
            advanceUntilIdle()
            val afterBatch = expectMostRecentItem()
            assertEquals(0, afterBatch.totalCount)
            assertEquals("已删除 1 项本地内容，并清理关联片单、收藏、书签与历史记录", afterBatch.message)
            assertFalse(afterBatch.selectionMode)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `metadata saves report success failure and can clear the message`() = runTest {
        val fixture = fixture("local_actions_metadata")
        var savedCallbacks = 0

        fixture.viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()

            fixture.actions.item.saveMetadata(LocalMediaMetadata(localId = fixture.firstId, title = "改名")) {
                savedCallbacks += 1
            }
            advanceUntilIdle()
            val saved = expectMostRecentItem()
            assertEquals("已保存元数据", saved.message)
            assertEquals(1, savedCallbacks)
            assertEquals("改名", saved.books.first { it.id == fixture.firstId }.metadata?.title)

            fixture.actions.item.saveMetadata(LocalMediaMetadata(localId = "missing", title = "无效")) {
                savedCallbacks += 1
            }
            advanceUntilIdle()
            val failed = expectMostRecentItem()
            assertEquals("保存元数据失败", failed.message)
            assertEquals(1, savedCallbacks)
            cancelAndIgnoreRemainingEvents()
        }
    }

}
