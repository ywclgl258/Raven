package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryUndoTokenTest {
    @get:Rule val mainRule = MainDispatcherRule()
    @get:Rule val tempFolder = TemporaryFolder()

    @Test
    fun `stale snackbar callbacks cannot consume a newer removal`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("history_undo_token"))
        for (id in listOf("first", "second")) {
            harness.historyRepository.saveReadingProgress(
                ReadingProgress(
                    siteId = SiteId.MANGACOPY,
                    mediaId = id,
                    url = "https://mangacopy.com/ch/$id",
                    title = id,
                    kind = MediaKind.COMIC,
                    currentPage = 1,
                    totalPages = 10,
                    updatedAt = 1_000L,
                ),
            )
        }
        val vm = HistoryViewModel(
            harness.historyRepository, harness.shelfRepository, harness.siteRegistry, harness.dispatchers,
        )

        vm.uiState.test {
            advanceUntilIdle()
            val entries = expectMostRecentItem().entries.associateBy { it.mediaId }
            vm.removeEntry(entries.getValue("first"))
            advanceUntilIdle()
            val oldToken = expectMostRecentItem().undoToken
            vm.removeEntry(entries.getValue("second"))
            advanceUntilIdle()
            val currentToken = expectMostRecentItem().undoToken
            assertNotEquals(oldToken, currentToken)

            vm.undoLastRemoval(expectedToken = oldToken)
            vm.dismissUndo(expectedToken = oldToken)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.undoAvailable)
            assertTrue(vm.uiState.value.entries.isEmpty())

            vm.undoLastRemoval(expectedToken = currentToken)
            advanceUntilIdle()
            assertEquals(listOf("second"), expectMostRecentItem().entries.map { it.mediaId })
            assertFalse(vm.uiState.value.undoAvailable)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
