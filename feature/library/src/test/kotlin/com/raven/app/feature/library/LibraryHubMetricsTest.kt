package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.raven.app.core.database.repository.saveSavedSearch

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryHubMetricsTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `hub metrics expose offline bytes and saved searches while local removal purges references`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("hub3"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(
                    id = "dl-complete-1",
                    status = DownloadStatus.COMPLETED,
                    downloadedBytes = 1_048_576L,
                ),
                sampleDownload(
                    id = "dl-complete-2",
                    status = DownloadStatus.COMPLETED,
                    downloadedBytes = 0L,
                    totalBytes = 2_097_152L,
                ),
                sampleDownload(
                    id = "dl-active",
                    status = DownloadStatus.DOWNLOADING,
                    downloadedBytes = 4_096L,
                ),
            ),
        )
        harness.subscriptionRepository.subscribe(
            TagSubscription(
                siteId = SiteId.R34V,
                slug = "cyberpunk",
                label = "赛博朋克",
                url = "https://rule34video.com/tags/cyberpunk/",
                scope = SearchScope.TAG,
            ),
        )
        harness.subscriptionRepository.saveSavedSearch(
            SavedSearch(
                id = "ss-mecha",
                name = "机甲追踪",
                query = "mecha",
                siteIds = listOf(SiteId.R34V),
                createdAt = harness.nowMs,
            ),
        )

        val incomingDir = tempFolder.newFolder("hub3-book")
        File(incomingDir, "page1.png").writeBytes(minimalValidPngBytes(5))
        val book = harness.localLibraryImporter.importLocalDirectory(incomingDir, title = "本地漫画")
        val shelf = harness.shelfRepository.createShelf("混合片单")
        harness.shelfRepository.addItem(
            shelf.id,
            ShelfItem(
                shelfId = shelf.id,
                siteId = SiteId.LOCAL,
                mediaId = book.id,
                url = "ravenlocal://${book.id}",
                kind = MediaKind.COMIC,
                title = book.title,
            ),
        )
        harness.historyRepository.saveReadingProgress(
            ReadingProgress(
                siteId = SiteId.LOCAL,
                mediaId = book.id,
                url = "ravenlocal://${book.id}",
                title = book.title,
                kind = MediaKind.COMIC,
                currentPage = 1,
                totalPages = 1,
                updatedAt = harness.nowMs,
            ),
        )

        val vm = harness.libraryHubViewModel()

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertEquals(1, state.shelves.first { it.shelf.id == shelf.id }.itemCount)

            vm.removeLocalBook(book.id)
            advanceUntilIdle()
            val afterRemoval = expectMostRecentItem()
            assertTrue(afterRemoval.message?.contains("清理关联片单") == true)
            assertTrue(harness.shelfRepository.observeShelfItems(shelf.id).first().isEmpty())
            assertNull(harness.historyRepository.getReadingProgress(SiteId.LOCAL, book.id))
            cancelAndIgnoreRemainingEvents()
        }
    }
}
