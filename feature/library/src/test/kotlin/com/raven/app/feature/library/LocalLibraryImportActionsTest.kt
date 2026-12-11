package com.raven.app.feature.library

import android.net.Uri
import app.cash.turbine.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class LocalLibraryImportActionsTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `each import entry point finishes with a status that can be cleared`() = runTest {
        val root = tempFolder.newFolder("local_import")
        seedLocalBook(root, "a".repeat(64), "Alpha Book")
        val harness = LibraryTestHarness(mainRule.dispatcher, root)
        val viewModel = LocalLibraryViewModel(
            localLibraryImporter = harness.localLibraryImporter,
            shelfRepository = harness.shelfRepository,
            historyRepository = harness.historyRepository,
            dispatchers = harness.dispatchers,
            favoriteRepository = harness.favoriteRepository,
            bookmarkRepository = harness.bookmarkRepository,
        )
        val actions = localLibraryActions(viewModel)

        viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()

            actions.imports.importArchive(Uri.parse("content://raven.test/incoming.cbz"))
            advanceUntilIdle()
            val archive = expectMostRecentItem().importState
            assertFalse(archive.isImporting)
            assertNotNull(archive.lastMessage)

            actions.imports.clearImportStatus()
            advanceUntilIdle()
            val cleared = expectMostRecentItem().importState
            assertNull(cleared.lastMessage)
            assertFalse(cleared.isError)

            actions.imports.importDirectory(Uri.parse("content://raven.test/tree"))
            advanceUntilIdle()
            assertNotNull(expectMostRecentItem().importState.lastMessage)

            actions.imports.importVideo(Uri.parse("content://raven.test/clip.mp4"))
            advanceUntilIdle()
            assertNotNull(expectMostRecentItem().importState.lastMessage)

            actions.imports.cancelImport()
            actions.imports.retryImport()
            advanceUntilIdle()
            assertFalse(expectMostRecentItem().importState.isImporting)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
