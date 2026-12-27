package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.model.DownloadErrorCategory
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

            actions.selection.enterSelection("q1")
            advanceUntilIdle()
            assertEquals(setOf("q1"), expectMostRecentItem().selectedIds)

            actions.selection.toggleSelection("c1")
            advanceUntilIdle()
            assertEquals(setOf("q1", "c1"), expectMostRecentItem().selectedIds)

            actions.selection.toggleSelection("q1")
            advanceUntilIdle()
            assertEquals(setOf("c1"), expectMostRecentItem().selectedIds)

            actions.selection.selectAllVisible()
            advanceUntilIdle()
            assertEquals(setOf("q1", "c1"), expectMostRecentItem().selectedIds)

            actions.selection.clearSelection()
            advanceUntilIdle()
            val cleared = expectMostRecentItem()
            assertFalse(cleared.selectionMode)
            assertTrue(cleared.selectedIds.isEmpty())

            actions.filters.selectTab(DownloadStatusTab.COMPLETED)
            actions.filters.updateSearchQuery("c1")
            actions.filters.toggleFiltersExpanded()
            actions.filters.selectKindFilter(DownloadKindFilter.COMIC)
            actions.filters.selectSiteFilter(SiteId.NHENTAI)
            actions.view.selectSort(DownloadSort.OLDEST)
            actions.view.selectGroupMode(DownloadGroupMode.SITE)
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
            actions.item.openPrimary(completed)
            assertEquals("c1", navigator.galleryOpens.single().mediaId)
            assertTrue(navigator.galleryOpens.single().offlineOnly)

            actions.item.openPrimary(sampleDownload(id = "q1", status = DownloadStatus.QUEUED))
            advanceUntilIdle()
            assertEquals(listOf("q1"), harness.downloadGateway.pausedIds)

            actions.item.openPrimary(sampleDownload(id = "p1", status = DownloadStatus.PAUSED))
            advanceUntilIdle()
            assertEquals(listOf("p1"), harness.downloadGateway.resumedIds)

            actions.item.openPrimary(sampleDownload(id = "f1", status = DownloadStatus.FAILED))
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

            actions.batch.pauseAll()
            advanceUntilIdle()
            assertTrue(harness.downloadGateway.pausedIds.contains("a1"))

            actions.batch.resumeAll()
            advanceUntilIdle()
            assertTrue(harness.downloadGateway.resumedIds.contains("p2"))

            actions.batch.syncFromDisk()
            advanceUntilIdle()
            assertEquals(1, harness.downloadGateway.syncFromDiskCount)

            actions.item.prioritize("q1")
            advanceUntilIdle()
            assertEquals(listOf("q1"), harness.downloadGateway.prioritizedIds)

            actions.groups.createGroup("新分组", setOf("q1"))
            advanceUntilIdle()
            assertEquals("新分组", harness.downloadStateRepository.getById("q1")?.groupName)

            actions.item.delete(sampleDownload(id = "c1"))
            advanceUntilIdle()
            assertTrue(harness.downloadGateway.deletedIds.isEmpty())
            actions.item.delete(requireNotNull(harness.downloadStateRepository.getById("c1")))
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

            actions.item.inspectIntegrity(sampleDownload(id = "c1", status = DownloadStatus.COMPLETED))
            advanceUntilIdle()
            assertEquals(listOf("c1"), harness.downloadGateway.inspectedIds)

            actions.item.dismissIntegritySheet()
            advanceUntilIdle()
            assertEquals(null, expectMostRecentItem().integrityState)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `toggleSelectionMode enters empty selection and batch pause resume retry act on selected`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl_actions_selected_ctrl"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(id = "dl_active", status = DownloadStatus.DOWNLOADING),
                sampleDownload(id = "dl_paused", status = DownloadStatus.PAUSED),
                sampleDownload(
                    id = "dl_failed",
                    status = DownloadStatus.FAILED,
                    errorCategory = DownloadErrorCategory.STORAGE,
                ),
            ),
        )
        val vm = viewModel(harness)
        val actions = downloadsScreenActions(vm, RecordingLibraryNavigator())
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertTrue(initial.hasStorageError)
            assertTrue(initial.isLowStorage)

            actions.selection.toggleSelectionMode()
            advanceUntilIdle()
            val emptySel = expectMostRecentItem()
            assertTrue(emptySel.selectionMode)
            assertTrue(emptySel.selectedIds.isEmpty())

            actions.selection.selectAllVisible()
            advanceUntilIdle()
            assertEquals(setOf("dl_active", "dl_paused", "dl_failed"), expectMostRecentItem().selectedIds)

            actions.batch.batchPauseSelected()
            actions.batch.batchResumeSelected()
            actions.batch.batchRetrySelected()
            advanceUntilIdle()

            assertTrue("dl_active" in harness.downloadGateway.pausedIds)
            assertTrue("dl_paused" in harness.downloadGateway.resumedIds)
            assertTrue("dl_failed" in harness.downloadGateway.retriedIds)

            actions.selection.toggleSelectionMode()
            advanceUntilIdle()
            assertFalse(expectMostRecentItem().selectionMode)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `completed downloads open each work detail offline`() {
        val navigator = RecordingLibraryNavigator()

        openDownloadedItem(navigator, sampleDownload("v1", kind = DownloadKind.VIDEO, status = DownloadStatus.COMPLETED))
        openDownloadedItem(navigator, sampleDownload("a1", kind = DownloadKind.AUDIO, status = DownloadStatus.COMPLETED))
        openDownloadedItem(navigator, sampleDownload("n1", kind = DownloadKind.NOVEL, status = DownloadStatus.COMPLETED))
        openDownloadedItem(navigator, sampleDownload("c1", kind = DownloadKind.COMIC, status = DownloadStatus.COMPLETED))
        openDownloadedItem(navigator, sampleDownload("p1", kind = DownloadKind.PHOTO, status = DownloadStatus.COMPLETED))

        assertTrue(navigator.videoOpens.single().offlineOnly)
        assertFalse(navigator.videoOpens.single().autoplay)
        assertEquals(true, navigator.audioRoute?.offlineOnly)
        assertTrue(navigator.novelOpens.single().offlineOnly)
        assertEquals(listOf("c1", "p1"), navigator.galleryOpens.map { it.mediaId })
        assertTrue(navigator.galleryOpens.all { it.offlineOnly })
        assertTrue(navigator.readerOpens.isEmpty())
    }
}
