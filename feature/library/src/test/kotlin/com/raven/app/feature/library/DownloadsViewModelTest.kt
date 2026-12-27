package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.media.download.DownloadNetworkPolicy
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun TestScope.collectFeedback(vm: DownloadsViewModel): List<String> {
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.actionFeedback.toList(messages) }
        return messages
    }

    @Test
    fun `status tabs extra filters and batch controls operate cleanly across video and gallery items`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl1"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(
                    id = "v1",
                    siteId = SiteId.R34V,
                    mediaId = "v1",
                    kind = DownloadKind.VIDEO,
                    status = DownloadStatus.DOWNLOADING,
                    title = "Action Clip",
                    groupName = "精选",
                ),
                sampleDownload(
                    id = "c1",
                    siteId = SiteId.NHENTAI,
                    mediaId = "c1",
                    kind = DownloadKind.COMIC,
                    status = DownloadStatus.COMPLETED,
                    title = "Classic Manga",
                    groupName = "精选",
                    completedUnits = 20,
                    totalUnits = 20,
                ),
                sampleDownload(
                    id = "p1",
                    siteId = SiteId.EVERIA,
                    mediaId = "p1",
                    kind = DownloadKind.PHOTO,
                    status = DownloadStatus.FAILED,
                    title = "Photo Album",
                    groupName = "写真集",
                    errorCategory = DownloadErrorCategory.NETWORK,
                    errorMessage = "timeout",
                ),
            ),
        )

        val vm = DownloadsViewModel(
            downloadGateway = harness.downloadGateway,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            preferencesRepository = harness.preferencesRepository,
            tagDictionary = harness.runtimeDictionary,
        )

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val allState = expectMostRecentItem()
            assertEquals(3, allState.allCount)
            assertEquals(1, allState.inProgressCount)
            assertEquals(1, allState.completedCount)
            assertEquals(1, allState.attentionCount)
            assertEquals(listOf("写真集", "精选"), allState.availableGroups)

            // Filter by status tab
            vm.selectTab(DownloadStatusTab.ATTENTION)
            advanceUntilIdle()
            assertEquals(listOf("p1"), expectMostRecentItem().items.map { it.id })

            // Filter by ALL + group + kind
            vm.selectTab(DownloadStatusTab.ALL)
            vm.selectGroupFilter("精选")
            vm.selectKindFilter(DownloadKindFilter.COMIC)
            advanceUntilIdle()
            assertEquals(listOf("c1"), expectMostRecentItem().items.map { it.id })

            // Reset filters and run batch pauseAll + resumeAll + retryAllFailed
            vm.resetExtraFilters()
            advanceUntilIdle()

            vm.pauseAll()
            advanceUntilIdle()
            assertEquals(listOf("v1"), harness.downloadGateway.pausedIds)
            assertEquals(DownloadStatus.PAUSED, harness.downloadStateRepository.getById("v1")?.status)

            vm.resumeAll()
            advanceUntilIdle()
            assertEquals(listOf("v1"), harness.downloadGateway.resumedIds)
            assertEquals(DownloadStatus.QUEUED, harness.downloadStateRepository.getById("v1")?.status)

            vm.retryAllFailed()
            advanceUntilIdle()
            assertTrue("p1" in harness.downloadGateway.retriedIds)
            assertEquals(DownloadStatus.QUEUED, harness.downloadStateRepository.getById("p1")?.status)

            // Network policy propagation
            harness.downloadGateway.mutableNetworkPolicy.value = DownloadNetworkPolicy(
                isAllowed = false,
                unmeteredOnly = true,
                isMetered = true,
                isConnected = true,
            )
            advanceUntilIdle()
            val policyState = expectMostRecentItem()
            assertFalse(policyState.networkPolicy.isAllowed)
            assertTrue(policyState.networkPolicy.isMetered)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `gallery integrity audit reports missing pages and repair re queues task while priority and group persist`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl2"))
        val comic = sampleDownload(
            id = "c-audit",
            siteId = SiteId.NHENTAI,
            mediaId = "999",
            kind = DownloadKind.COMIC,
            status = DownloadStatus.COMPLETED,
            title = "Corrupted Book",
            priority = 1,
        )
        harness.downloadStateRepository.upsert(comic)
        harness.downloadGateway.auditResults["c-audit"] = GalleryAudit(
            totalPages = 10,
            validPages = listOf(1, 2, 3, 4, 5, 6, 7, 8),
            missingPages = listOf(9),
            corruptPages = listOf(10),
            totalBytes = 8_000_000L,
        )

        val vm = DownloadsViewModel(
            downloadGateway = harness.downloadGateway,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            preferencesRepository = harness.preferencesRepository,
            tagDictionary = harness.runtimeDictionary,
        )

        val feedback = collectFeedback(vm)
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            vm.inspectIntegrity(comic)
            vm.dismissIntegritySheet()
            advanceUntilIdle()
            assertNull(vm.uiState.value.integrityState)

            // Inspect integrity -> exposes audit in integrityState
            vm.inspectIntegrity(comic)
            advanceUntilIdle()
            val audited = expectMostRecentItem()
            assertNotNull(audited.integrityState?.audit)
            assertFalse(audited.integrityState?.audit?.isComplete ?: true)
            assertEquals(listOf(9), audited.integrityState?.audit?.missingPages)
            assertEquals(listOf(10), audited.integrityState?.audit?.corruptPages)

            // Repair -> calls gateway.repair and clears sheet
            vm.repairGallery(comic)
            advanceUntilIdle()
            val repaired = expectMostRecentItem()
            assertNull(repaired.integrityState)
            assertEquals(listOf("c-audit"), harness.downloadGateway.repairedIds)
            assertEquals(DownloadStatus.QUEUED, harness.downloadStateRepository.getById("c-audit")?.status)
            assertEquals("已将缺失或损坏页加入修复队列", feedback.single())

            // Priority, group, and delete
            vm.movePriority("c-audit", +2)
            vm.prioritize("c-audit")
            vm.setGroup("c-audit", "待补全")
            advanceUntilIdle()
            val updated = harness.downloadStateRepository.getById("c-audit")!!
            assertEquals("待补全", updated.groupName)
            assertTrue(updated.priority >= 3)

            vm.delete(comic)
            advanceUntilIdle()
            assertEquals(updated, harness.downloadStateRepository.getById("c-audit"))
            assertTrue(feedback.last().contains("状态已变化"))

            vm.delete(updated)
            advanceUntilIdle()
            assertNull(harness.downloadStateRepository.getById("c-audit"))
            assertTrue(feedback.last().contains("已删除"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `cached tags support translated search multi tag matching grouped sections and collapse`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl-tags"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(id = "a", mediaId = "media-a", title = "Beta"),
                sampleDownload(id = "b", mediaId = "media-b", title = "Alpha"),
                sampleDownload(id = "c", mediaId = "media-c", title = "Gamma"),
            ),
        )
        harness.mediaTagCacheRepository.upsertTags(
            SiteId.NHENTAI,
            "media-a",
            listOf(
                TagRef(slug = "artist:alice", label = "Alice"),
                TagRef(slug = "tentacles", label = "tentacles"),
            ),
        )
        harness.mediaTagCacheRepository.upsertTags(
            SiteId.NHENTAI,
            "media-b",
            listOf(TagRef(slug = "artist:alice", label = "Alice")),
        )
        harness.mediaTagCacheRepository.upsertTags(
            SiteId.NHENTAI,
            "media-c",
            listOf(TagRef(slug = "tentacles", label = "tentacles")),
        )
        val vm = DownloadsViewModel(
            downloadGateway = harness.downloadGateway,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            preferencesRepository = harness.preferencesRepository,
            tagDictionary = harness.runtimeDictionary,
        )

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertEquals(2, initial.availableTags.size)
            assertEquals(setOf("artist", ""), initial.tagNamespaces.map { it.key }.toSet())
            assertEquals("触手", initial.availableTags.first { it.key == ":tentacles" }.label)

            vm.updateSearchQuery("触手")
            advanceUntilIdle()
            assertEquals(listOf("a", "c"), expectMostRecentItem().items.map { it.id }.sorted())

            vm.resetExtraFilters()
            vm.toggleTag("artist:alice")
            advanceUntilIdle()
            assertEquals(listOf("a", "b"), expectMostRecentItem().items.map { it.id }.sorted())

            vm.toggleTag(":tentacles")
            advanceUntilIdle()
            assertEquals(listOf("a", "b", "c"), expectMostRecentItem().items.map { it.id }.sorted())

            vm.toggleTagMatchAll()
            advanceUntilIdle()
            val allMatching = expectMostRecentItem()
            assertEquals(listOf("a"), allMatching.items.map { it.id })
            assertTrue(allMatching.tagMatchAll)

            vm.selectGroupMode(DownloadGroupMode.TAG)
            advanceUntilIdle()
            val grouped = expectMostRecentItem()
            assertEquals(DownloadGroupMode.TAG, grouped.groupMode)
            assertEquals(setOf("artist:alice", ":tentacles"), grouped.sections.map {
                it.key.removePrefix("TAG:named:")
            }.toSet())
            assertTrue(grouped.sections.all { section -> section.items.map { it.id } == listOf("a") })

            vm.toggleSection(grouped.sections.first().key)
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().sections.first { it.key == grouped.sections.first().key }.isCollapsed)

            assertEquals("TAG", harness.settingsDataStore.currentSettings().downloadView.groupMode)
            assertTrue(harness.settingsDataStore.currentSettings().downloadView.tagMatchAll)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `sort preference persists and custom groups support batch create rename merge and clear`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl-groups"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(id = "1", title = "Charlie", createdAt = 10L),
                sampleDownload(id = "2", title = "Alpha", createdAt = 30L),
                sampleDownload(id = "3", title = "Bravo", createdAt = 20L, groupName = "已有"),
            ),
        )
        val vm = DownloadsViewModel(
            downloadGateway = harness.downloadGateway,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            preferencesRepository = harness.preferencesRepository,
            tagDictionary = harness.runtimeDictionary,
        )

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            expectMostRecentItem()

            vm.selectSort(DownloadSort.TITLE)
            advanceUntilIdle()
            assertEquals(listOf("2", "3", "1"), expectMostRecentItem().items.map { it.id })
            assertEquals("TITLE", harness.settingsDataStore.currentSettings().downloadView.sort)

            vm.createGroup("长途", setOf("1", "2"))
            advanceUntilIdle()
            assertEquals("长途", harness.downloadStateRepository.getById("1")?.groupName)
            assertEquals("长途", harness.downloadStateRepository.getById("2")?.groupName)
            assertEquals(listOf("已有", "长途"), expectMostRecentItem().availableGroups)

            vm.selectGroupMode(DownloadGroupMode.CUSTOM)
            advanceUntilIdle()
            val grouped = expectMostRecentItem()
            assertEquals(listOf("已有", "长途"), grouped.sections.map { it.title })
            assertEquals(listOf("2", "1"), grouped.sections.first { it.title == "长途" }.items.map { it.id })

            vm.renameGroup("长途", "已有")
            advanceUntilIdle()
            val merged = expectMostRecentItem()
            assertEquals(listOf("已有"), merged.availableGroups)
            assertEquals("已有", harness.downloadStateRepository.getById("1")?.groupName)
            assertEquals(3, merged.groupSummaries.single().itemCount)

            vm.clearGroup("已有")
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().availableGroups.isEmpty())
            assertEquals(3, harness.downloadStateRepository.observeAll().first().size)
            assertTrue(harness.downloadStateRepository.observeAll().first().all { it.groupName.isEmpty() })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `reserved looking custom group name does not collide with synthetic ungrouped section`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl-reserved-group"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(id = "named", title = "Named", groupName = "__ungrouped__"),
                sampleDownload(id = "plain", title = "Plain", groupName = ""),
            ),
        )
        val vm = DownloadsViewModel(
            downloadGateway = harness.downloadGateway,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            preferencesRepository = harness.preferencesRepository,
            tagDictionary = harness.runtimeDictionary,
        )

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            vm.selectGroupMode(DownloadGroupMode.CUSTOM)
            advanceUntilIdle()
            val sections = expectMostRecentItem().sections
            assertEquals(listOf("__ungrouped__", "未分组"), sections.map { it.title })
            assertEquals(2, sections.map { it.key }.distinct().size)
            assertEquals(listOf("named"), sections[0].items.map { it.id })
            assertEquals(listOf("plain"), sections[1].items.map { it.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `cleaning completed deletes only completed downloads and reports released bytes`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl-clean-completed"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(
                    id = "done-a",
                    title = "Done A",
                    status = DownloadStatus.COMPLETED,
                    downloadedBytes = 1_048_576L,
                    totalBytes = 2_097_152L,
                ),
                sampleDownload(
                    id = "done-b",
                    title = "Done B",
                    status = DownloadStatus.COMPLETED,
                    downloadedBytes = 1_048_576L,
                    totalBytes = null,
                ),
                sampleDownload(
                    id = "active",
                    title = "Active",
                    status = DownloadStatus.DOWNLOADING,
                    totalBytes = 8_388_608L,
                ),
                sampleDownload(
                    id = "paused",
                    title = "Paused",
                    status = DownloadStatus.PAUSED,
                ),
                sampleDownload(
                    id = "failed",
                    title = "Failed",
                    status = DownloadStatus.FAILED,
                    errorCategory = DownloadErrorCategory.NETWORK,
                ),
                sampleDownload(
                    id = "cancelled",
                    title = "Cancelled",
                    status = DownloadStatus.CANCELLED,
                ),
            ),
        )

        val vm = DownloadsViewModel(
            downloadGateway = harness.downloadGateway,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            preferencesRepository = harness.preferencesRepository,
            tagDictionary = harness.runtimeDictionary,
        )

        val feedback = collectFeedback(vm)
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertEquals(2, initial.completedCount)
            assertEquals(3_145_728L, initial.totalCompletedBytes)

            vm.deleteCompletedDownloads()
            advanceUntilIdle()
            val cleaned = expectMostRecentItem()

            assertEquals(setOf("done-a", "done-b"), harness.downloadGateway.deletedIds.toSet())
            assertEquals(0, cleaned.completedCount)
            assertEquals(0L, cleaned.totalCompletedBytes)
            assertEquals(4, cleaned.allCount)
            assertEquals("已清理 2 个已完成下载，释放 3 MB", feedback.single())

            assertEquals(DownloadStatus.DOWNLOADING, harness.downloadStateRepository.getById("active")?.status)
            assertEquals(DownloadStatus.PAUSED, harness.downloadStateRepository.getById("paused")?.status)
            assertEquals(DownloadStatus.FAILED, harness.downloadStateRepository.getById("failed")?.status)
            assertEquals(DownloadStatus.CANCELLED, harness.downloadStateRepository.getById("cancelled")?.status)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `batch retry requeues failed and cancelled items without touching active or completed downloads`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl-retry-attention"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(
                    id = "failed",
                    title = "Failed",
                    status = DownloadStatus.FAILED,
                    errorCategory = DownloadErrorCategory.NOT_FOUND,
                ),
                sampleDownload(
                    id = "cancelled",
                    title = "Cancelled",
                    status = DownloadStatus.CANCELLED,
                ),
                sampleDownload(
                    id = "active",
                    title = "Active",
                    status = DownloadStatus.DOWNLOADING,
                ),
                sampleDownload(
                    id = "done",
                    title = "Done",
                    status = DownloadStatus.COMPLETED,
                ),
            ),
        )

        val vm = DownloadsViewModel(
            downloadGateway = harness.downloadGateway,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            preferencesRepository = harness.preferencesRepository,
            tagDictionary = harness.runtimeDictionary,
        )

        val feedback = collectFeedback(vm)
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().attentionCount)

            vm.retryAllFailed()
            advanceUntilIdle()
            assertEquals(0, expectMostRecentItem().attentionCount)

            assertEquals(setOf("failed", "cancelled"), harness.downloadGateway.retriedIds.toSet())
            assertEquals(DownloadStatus.QUEUED, harness.downloadStateRepository.getById("failed")?.status)
            assertEquals(DownloadStatus.QUEUED, harness.downloadStateRepository.getById("cancelled")?.status)
            assertEquals(DownloadStatus.DOWNLOADING, harness.downloadStateRepository.getById("active")?.status)
            assertEquals(DownloadStatus.COMPLETED, harness.downloadStateRepository.getById("done")?.status)
            assertEquals("已重新加入 2 个需处理任务", feedback.single())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `site scoped downloads scope stats and batch operations to that site only`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl-site-scope"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(id = "m1", siteId = SiteId.NHENTAI, mediaId = "m1", kind = DownloadKind.COMIC, status = DownloadStatus.COMPLETED, title = "本站已完成", completedUnits = 12, totalUnits = 12),
                sampleDownload(id = "m2", siteId = SiteId.NHENTAI, mediaId = "m2", kind = DownloadKind.COMIC, status = DownloadStatus.DOWNLOADING, title = "本站进行中"),
                sampleDownload(id = "o1", siteId = SiteId.R34V, mediaId = "o1", kind = DownloadKind.VIDEO, status = DownloadStatus.COMPLETED, title = "他站已完成"),
                sampleDownload(id = "o2", siteId = SiteId.R34V, mediaId = "o2", kind = DownloadKind.VIDEO, status = DownloadStatus.DOWNLOADING, title = "他站进行中"),
            ),
        )

        val vm = DownloadsViewModel(
            downloadGateway = harness.downloadGateway,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            preferencesRepository = harness.preferencesRepository,
            tagDictionary = harness.runtimeDictionary,
        )

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().completedCount)

            vm.selectSiteFilter(SiteId.NHENTAI)
            advanceUntilIdle()
            val scoped = expectMostRecentItem()
            assertEquals(SiteId.NHENTAI, scoped.siteFilter)
            assertEquals(1, scoped.completedCount)
            assertEquals(1, scoped.activeTransferCount)
            assertEquals(2, scoped.allCount)

            vm.deleteCompletedDownloads()
            advanceUntilIdle()
            assertEquals(listOf("m1"), harness.downloadGateway.deletedIds)
            assertNotNull(harness.downloadStateRepository.getById("o1"))

            vm.pauseAll()
            advanceUntilIdle()
            assertEquals(listOf("m2"), harness.downloadGateway.pausedIds)
            assertEquals(DownloadStatus.DOWNLOADING, harness.downloadStateRepository.getById("o2")?.status)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `deleteCompletedDownloads protects pinnedKeep by default and includes pinned when requested`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl-pinned-clean"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(
                    id = "c-normal",
                    status = DownloadStatus.COMPLETED,
                    title = "普通已完成",
                    pinnedKeep = false,
                    downloadedBytes = 1_000L,
                    totalBytes = 1_000L,
                ),
                sampleDownload(
                    id = "c-pinned",
                    status = DownloadStatus.COMPLETED,
                    title = "标记保留已完成",
                    pinnedKeep = true,
                    downloadedBytes = 2_000L,
                    totalBytes = 2_000L,
                ),
            ),
        )

        val vm = DownloadsViewModel(
            downloadGateway = harness.downloadGateway,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            preferencesRepository = harness.preferencesRepository,
            tagDictionary = harness.runtimeDictionary,
        )

        val feedback = collectFeedback(vm)
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertEquals(2, initial.completedCount)
            assertEquals(1, initial.pinnedCompletedCount)
            assertEquals(1, initial.cleanableCompletedCount)
            assertEquals(1_000L, initial.cleanableCompletedBytes)

            // Default cleanup skips pinnedKeep == true
            vm.deleteCompletedDownloads(includePinned = false)
            advanceUntilIdle()
            assertEquals(listOf("c-normal"), harness.downloadGateway.deletedIds)
            assertNotNull(harness.downloadStateRepository.getById("c-pinned"))
            assertTrue(feedback.single().contains("已跳过 1 项标记保留"))

            // Second default cleanup with only pinned item remaining reports skip without deleting
            vm.deleteCompletedDownloads(includePinned = false)
            advanceUntilIdle()
            assertEquals(listOf("c-normal"), harness.downloadGateway.deletedIds)
            assertEquals("已跳过 1 项标记保留的下载，当前没有可清理的已完成下载", feedback.last())

            harness.downloadStateRepository.upsert(
                sampleDownload(id = "late-pin", status = DownloadStatus.COMPLETED, title = "Recently pinned"),
            )
            advanceUntilIdle()
            expectMostRecentItem()
            vm.deleteCompletedDownloads(includePinned = false)
            harness.downloadStateRepository.setPinnedKeep("late-pin", true)
            advanceUntilIdle()
            assertEquals(listOf("c-normal"), harness.downloadGateway.deletedIds)
            assertTrue(feedback.last().contains("正在使用或状态已变化"))
            harness.downloadStateRepository.delete("late-pin")
            advanceUntilIdle()
            expectMostRecentItem()

            // Explicit includePinned = true deletes the pinned item
            vm.deleteCompletedDownloads(includePinned = true)
            advanceUntilIdle()
            assertEquals(listOf("c-normal", "c-pinned"), harness.downloadGateway.deletedIds)
            assertNull(harness.downloadStateRepository.getById("c-pinned"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `togglePinnedKeep cancelQueued priority sort switch batch dismiss and multi-select work cleanly`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("dl-phase3"))
        harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(
                    id = "q1",
                    kind = DownloadKind.COMIC,
                    status = DownloadStatus.QUEUED,
                    title = "排队漫画",
                ),
                sampleDownload(
                    id = "d1",
                    kind = DownloadKind.PHOTO,
                    status = DownloadStatus.COMPLETED,
                    title = "完成写真",
                    pinnedKeep = true,
                ),
                sampleDownload(
                    id = "d2",
                    kind = DownloadKind.VIDEO,
                    status = DownloadStatus.COMPLETED,
                    title = "完成视频",
                    pinnedKeep = false,
                ),
            ),
        )
        harness.downloadGateway.mutableBatchProgress.value =
            com.raven.app.core.media.download.BatchEnqueueProgress(
                total = 2,
                processed = 2,
                added = 1,
                errors = listOf("1 项解析失败"),
                isRunning = false,
            )

        val vm = DownloadsViewModel(
            downloadGateway = harness.downloadGateway,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            preferencesRepository = harness.preferencesRepository,
            tagDictionary = harness.runtimeDictionary,
        )

        val feedback = collectFeedback(vm)
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertTrue(initial.showBatchBanner)

            vm.dismissBatchErrors()
            advanceUntilIdle()
            assertFalse(expectMostRecentItem().showBatchBanner)

            // Priority move switches sort to QUEUE even for COMIC/PHOTO
            vm.selectSort(DownloadSort.TITLE)
            advanceUntilIdle()
            val comicItem = expectMostRecentItem().allItems.first { it.id == "q1" }
            vm.prioritize(comicItem.id)
            advanceUntilIdle()
            val afterPrioritize = expectMostRecentItem()
            assertEquals(DownloadSort.QUEUE, afterPrioritize.sort)
            assertEquals(listOf("q1"), harness.downloadGateway.prioritizedIds)

            // Cancel queued marks CANCELLED
            vm.cancelQueued(comicItem)
            advanceUntilIdle()
            assertEquals(listOf("q1"), harness.downloadGateway.cancelledIds)
            assertEquals(DownloadStatus.CANCELLED, harness.downloadStateRepository.getById("q1")?.status)
            assertTrue(feedback.last().contains("可随时重试"))
            vm.retry(comicItem.id)
            advanceUntilIdle()
            assertEquals(DownloadStatus.QUEUED, harness.downloadStateRepository.getById("q1")?.status)
            assertEquals("已重新加入下载队列", feedback.last())
            vm.retry(comicItem.id)
            advanceUntilIdle()
            assertEquals("任务暂时无法重试", feedback.last())

            // Toggle pinnedKeep emits feedback
            val videoItem = expectMostRecentItem().allItems.first { it.id == "d2" }
            vm.togglePinnedKeep(videoItem)
            advanceUntilIdle()
            assertTrue(harness.downloadStateRepository.getById("d2")?.pinnedKeep == true)
            assertTrue(feedback.last().contains("标记保留"))

            // Multi-select drag range + batch delete skipping pinned items
            vm.selectRange(listOf("d1", "d2"))
            advanceUntilIdle()
            assertEquals(setOf("d1", "d2"), expectMostRecentItem().selectedIds)
            vm.batchDeleteSelected(includePinned = false)
            advanceUntilIdle()
            assertTrue(harness.downloadGateway.deletedIds.isEmpty())
            assertTrue(feedback.last().contains("标记保留"))

            vm.batchDeleteSelected(includePinned = true)
            advanceUntilIdle()
            assertEquals(setOf("d1", "d2"), harness.downloadGateway.deletedIds.toSet())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
