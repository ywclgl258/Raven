package com.raven.app.feature.library

import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryHubBehaviorTest {

    @Test
    fun `resolveInitialLibraryHubTab leaves existing selection untouched when initialTab is null`() {
        assertNull(resolveInitialLibraryHubTab(null))
        assertNull(resolveInitialLibraryHubTab(""))
        assertNull(resolveInitialLibraryHubTab("unknown"))
        assertEquals(LibraryHubTab.DOWNLOADS, resolveInitialLibraryHubTab("downloads"))
        assertEquals(LibraryHubTab.DOWNLOADS, resolveInitialLibraryHubTab("DOWNLOADS"))
        assertEquals(LibraryHubTab.LOCAL, resolveInitialLibraryHubTab("local"))
        assertEquals(LibraryHubTab.IMAGE_FAVORITES, resolveInitialLibraryHubTab("images"))
        assertEquals(LibraryHubTab.FAVORITES, resolveInitialLibraryHubTab("favorites"))
        assertEquals(LibraryHubTab.SHELVES, resolveInitialLibraryHubTab("shelves"))
    }

    @Test
    fun `resolveLibraryHubTopBarTitle shows hub title on top level and subpage title with back button`() {
        assertEquals(
            "鸦巢",
            resolveLibraryHubTopBarTitle(
                selectedTab = LibraryHubTab.DOWNLOADS,
                showBackButton = false,
                explicitTitle = "离线下载",
            ),
        )
        assertEquals(
            "离线下载",
            resolveLibraryHubTopBarTitle(
                selectedTab = LibraryHubTab.SHELVES,
                showBackButton = true,
                explicitTitle = "离线下载",
                tabChangedByUser = false,
            ),
        )
        assertEquals(
            "单图收藏",
            resolveLibraryHubTopBarTitle(
                selectedTab = LibraryHubTab.IMAGE_FAVORITES,
                showBackButton = true,
                explicitTitle = "离线下载",
                tabChangedByUser = true,
            ),
        )
        assertEquals(
            "全部收藏",
            resolveLibraryHubTopBarTitle(
                selectedTab = LibraryHubTab.FAVORITES,
                showBackButton = true,
                explicitTitle = null,
            ),
        )
        assertEquals(
            "片单",
            resolveLibraryHubTopBarTitle(
                selectedTab = LibraryHubTab.SHELVES,
                showBackButton = true,
                explicitTitle = null,
            ),
        )
    }

    @Test
    fun `download cover primary action hides only for completed items and progress clearance tracks active bars`() {
        assertFalse(showsDownloadCoverPrimaryAction(DownloadStatus.COMPLETED))
        for (status in DownloadStatus.entries.filterNot { it == DownloadStatus.COMPLETED }) {
            assertTrue("Expected cover primary action for $status", showsDownloadCoverPrimaryAction(status))
        }

        val completed = sampleItem(DownloadStatus.COMPLETED, progress = 1f)
        val downloadingIndeterminate = sampleItem(DownloadStatus.DOWNLOADING, progress = 0f)
        val pausedWithProgress = sampleItem(DownloadStatus.PAUSED, progress = 0.4f)
        val queuedZero = sampleItem(DownloadStatus.QUEUED, progress = 0f)

        assertFalse(hasDownloadPosterProgressBar(completed))
        assertTrue(hasDownloadPosterProgressBar(downloadingIndeterminate))
        assertTrue(hasDownloadPosterProgressBar(pausedWithProgress))
        assertFalse(hasDownloadPosterProgressBar(queuedZero))
    }

    @Test
    fun `filterCustomShelvesForHub omits built in watch later shelf`() {
        val watchLater = ShelfWithSummary(
            shelf = Shelf(id = Shelf.WATCH_LATER_ID, name = "稍后观看", isSystem = true),
            itemCount = 3,
            completedCount = 0,
            previewCoverUrls = emptyList(),
        )
        val custom = ShelfWithSummary(
            shelf = Shelf(id = "custom_1", name = "周末精选", isSystem = false),
            itemCount = 5,
            completedCount = 1,
            previewCoverUrls = emptyList(),
        )

        val filtered = filterCustomShelvesForHub(listOf(watchLater, custom))
        assertEquals(listOf("custom_1"), filtered.map { it.shelf.id })
    }

    private fun sampleItem(status: DownloadStatus, progress: Float) = DownloadItem(
        id = "iwara:1:720p",
        siteId = SiteId.IWARA,
        mediaId = "1",
        url = "https://example.test/1",
        title = "Sample",
        kind = DownloadKind.VIDEO,
        status = status,
        progressFraction = progress,
    )
}
