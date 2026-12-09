package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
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
class DownloadsScreenActionsTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun viewModel(harness: LibraryTestHarness) = DownloadsViewModel(
        downloadGateway = harness.downloadGateway,
        siteRegistry = harness.siteRegistry,
        dispatchers = harness.dispatchers,
        mediaTagCacheRepository = harness.mediaTagCacheRepository,
        tagOverrideRepository = harness.mediaTagOverrideRepository,
        authorOverrideRepository = harness.mediaAuthorOverrideRepository,
        preferencesRepository = harness.preferencesRepository,
        tagDictionary = harness.runtimeDictionary,
    )

    private suspend fun harnessWithTwoItems(name: String): LibraryTestHarness {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(name))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(id = "q1", siteId = SiteId.NHENTAI, mediaId = "q1", kind = DownloadKind.COMIC),
                sampleDownload(
                    id = "c1",
                    siteId = SiteId.NHENTAI,
                    mediaId = "c1",
                    kind = DownloadKind.COMIC,
                    status = DownloadStatus.COMPLETED,
                    completedUnits = 20,
                    totalUnits = 20,
                ),
            ),
        )
        return harness
    }

    @Test
    fun `tab filter and selection actions reach the view model state`() = runTest {
        val harness = harnessWithTwoItems("dl_actions_filters")
        val vm = viewModel(harness)
        val actions = downloadsScreenActions(vm, RecordingLibraryNavigator())

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            actions.enterSelection("q1")
            advanceUntilIdle()
            assertEquals(setOf("q1"), expectMostRecentItem().selectedIds)

            actions.toggleSelection("c1")
            advanceUntilIdle()
            assertEquals(setOf("q1", "c1"), expectMostRecentItem().selectedIds)

            actions.toggleSelection("q1")
            advanceUntilIdle()
            assertEquals(setOf("c1"), expectMostRecentItem().selectedIds)

            actions.selectAllVisible()
            advanceUntilIdle()
            assertEquals(setOf("q1", "c1"), expectMostRecentItem().selectedIds)

            actions.clearSelection()
            advanceUntilIdle()
            val cleared = expectMostRecentItem()
            assertFalse(cleared.selectionMode)
            assertTrue(cleared.selectedIds.isEmpty())

            actions.selectTab(DownloadStatusTab.COMPLETED)
            actions.updateSearchQuery("c1")
            actions.toggleFiltersExpanded()
            actions.selectKindFilter(DownloadKindFilter.COMIC)
            actions.selectSiteFilter(SiteId.NHENTAI)
            actions.selectSort(DownloadSort.OLDEST)
            actions.selectGroupMode(DownloadGroupMode.SITE)
            advanceUntilIdle()

            val filtered = expectMostRecentItem()
            assertEquals(DownloadStatusTab.COMPLETED, filtered.selectedTab)
            assertEquals("c1", filtered.searchQuery)
            assertTrue(filtered.filtersExpanded)
            assertEquals(DownloadKindFilter.COMIC, filtered.kindFilter)
            assertEquals(SiteId.NHENTAI, filtered.siteFilter)
            assertEquals(DownloadSort.OLDEST, filtered.sort)
            assertEquals(DownloadGroupMode.SITE, filtered.groupMode)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `primary action dispatches by download status`() = runTest {
        val harness = harnessWithTwoItems("dl_actions_primary")
        val vm = viewModel(harness)
        val navigator = RecordingLibraryNavigator()
        val actions = downloadsScreenActions(vm, navigator)
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            val completed = sampleDownload(
                id = "c1",
                siteId = SiteId.NHENTAI,
                mediaId = "c1",
                kind = DownloadKind.COMIC,
                status = DownloadStatus.COMPLETED,
            )
            actions.openPrimary(completed)
            assertEquals("c1", navigator.readerOpens.single().mediaId)
            assertTrue(navigator.readerOpens.single().offlineOnly)

            actions.openPrimary(sampleDownload(id = "q1", status = DownloadStatus.QUEUED))
            advanceUntilIdle()
            assertEquals(listOf("q1"), harness.downloadGateway.pausedIds)

            actions.openPrimary(sampleDownload(id = "p1", status = DownloadStatus.PAUSED))
            advanceUntilIdle()
            assertEquals(listOf("p1"), harness.downloadGateway.resumedIds)

            actions.openPrimary(sampleDownload(id = "f1", status = DownloadStatus.FAILED))
            advanceUntilIdle()
            assertEquals(listOf("f1"), harness.downloadGateway.retriedIds)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `batch group and transfer actions delegate to the download gateway`() = runTest {
        val harness = harnessWithTwoItems("dl_actions_batch")
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(id = "a1", status = DownloadStatus.DOWNLOADING),
                sampleDownload(id = "p2", status = DownloadStatus.PAUSED),
            ),
        )
        val vm = viewModel(harness)
        val actions = downloadsScreenActions(vm, RecordingLibraryNavigator())
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            actions.pauseAll()
            advanceUntilIdle()
            assertTrue(harness.downloadGateway.pausedIds.contains("a1"))

            actions.resumeAll()
            advanceUntilIdle()
            assertTrue(harness.downloadGateway.resumedIds.contains("p2"))

            actions.syncFromDisk()
            advanceUntilIdle()
            assertEquals(1, harness.downloadGateway.syncFromDiskCount)

            actions.prioritize("q1")
            advanceUntilIdle()
            assertEquals(listOf("q1"), harness.downloadGateway.prioritizedIds)

            actions.createGroup("新分组", setOf("q1"))
            advanceUntilIdle()
            assertEquals("新分组", harness.downloadStateRepository.getById("q1")?.groupName)

            actions.delete(sampleDownload(id = "c1"))
            advanceUntilIdle()
            assertEquals(listOf("c1"), harness.downloadGateway.deletedIds)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `integrity inspection surfaces the audit result for the selected item`() = runTest {
        val harness = harnessWithTwoItems("dl_actions_integrity")
        val vm = viewModel(harness)
        val actions = downloadsScreenActions(vm, RecordingLibraryNavigator())
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            actions.inspectIntegrity(sampleDownload(id = "c1", status = DownloadStatus.COMPLETED))
            advanceUntilIdle()
            assertEquals(listOf("c1"), harness.downloadGateway.inspectedIds)

            actions.dismissIntegritySheet()
            advanceUntilIdle()
            assertEquals(null, expectMostRecentItem().integrityState)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
