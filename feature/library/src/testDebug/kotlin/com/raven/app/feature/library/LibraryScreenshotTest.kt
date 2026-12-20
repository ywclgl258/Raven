package com.raven.app.feature.library

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.testing.screenshot.RavenScreenshotTest
import com.raven.app.testing.screenshot.ScreenshotViewport
import org.junit.Assert.assertTrue

class LibraryScreenshotTest : RavenScreenshotTest() {
    override fun render(viewport: ScreenshotViewport) {
        val siteId = SiteId("screenshot-library")
        val state = LibraryHubUiState(
            selectedTab = LibraryHubTab.SHELVES,
            historyCount = 12,
            favoriteCount = 28,
            completedDownloadCount = 8,
            completedDownloadBytes = 48L * 1024 * 1024,
            activeDownloadCount = 2,
            unreadInboxCount = 3,
            watchLaterItems = listOf("Night Train", "The Atlas Room", "Winter Orchard").mapIndexed { index, title ->
                ShelfItem(
                    shelfId = Shelf.WATCH_LATER_ID,
                    siteId = siteId,
                    mediaId = "comic-$index",
                    url = "https://screenshot.invalid/comics/$index",
                    kind = MediaKind.COMIC,
                    title = title,
                    pageCount = 24 + index,
                )
            },
            shelves = listOf(
                ShelfWithSummary(Shelf("weekend", "Weekend reading", note = "Short stories", isPinned = true), 6, 2),
                ShelfWithSummary(Shelf("archive", "Travel journals"), 4, 1),
            ),
            siteLabels = mapOf(siteId to "Raven Comics"),
        )

        capture("library", viewport, "library_hub_screen", {
            compose.onNodeWithTag("hub_watch_later_shelf", useUnmergedTree = true).assertIsDisplayed()
            val first = compose.onNodeWithTag("shelf_card_weekend").getUnclippedBoundsInRoot()
            assertTrue(first.right - first.left <= 320.dp)
            compose.onNodeWithTag("shelf_card_more_weekend").assertIsDisplayed()
            if (viewport.widthDp >= 600) {
                val next = compose.onNodeWithTag("shelf_card_archive").getUnclippedBoundsInRoot()
                assertTrue(next.left > first.right && next.right <= viewport.widthDp.dp)
            }
        }) {
            LibraryHubScreenContent(
                uiState = state,
                navigator = ScreenshotLibraryNavigator,
                onSelectTab = {},
                shelfActions = LibraryHubShelfActions(
                    onCreateShelf = { _, _, _ -> },
                    onUpdateShelf = { _, _, _, _ -> },
                    onToggleShelfPinned = {},
                    onDeleteShelf = {},
                    onSaveSmartShelf = { _, _, _, _, _, _, _ -> },
                    onDeleteSmartShelf = {},
                    onDismissMessage = {},
                ),
                contentSlots = LibraryHubContentSlots(),
                topBarStates = LibraryHubTopBarStates(),
            )
        }
    }
}

class ProfileScreenshotTest : RavenScreenshotTest() {
    override fun render(viewport: ScreenshotViewport) {
        val work = MediaItem(SiteId("screenshot-library"), "novel", "", MediaKind.COMIC, "The Paper Observatory")
        val hero = ProfileHeroItem(
            source = ProfileHeroSource.CONTINUE_ACTIVITY,
            siteId = work.siteId,
            siteLabel = "Raven Comics",
            mediaId = work.id,
            url = work.url,
            kind = work.kind,
            title = work.title,
            coverUrl = work.coverUrl,
            progressFraction = 0.45f,
            statusBadge = "继续阅读",
            resumeCaption = "Raven Comics · 第 9 / 20 页",
            ctaLabel = "继续阅读",
            mediaItem = work,
        )
        capture("profile", viewport, "profile_screen", {
            val resume = compose.onNodeWithTag("profile_hero_card").getUnclippedBoundsInRoot()
            val history = compose.onNodeWithTag("profile_history_row").getUnclippedBoundsInRoot()
            if (viewport.widthDp >= 600) {
                assertTrue(history.left >= resume.right && history.top < resume.bottom)
            } else {
                assertTrue(history.top >= resume.bottom)
            }
        }) {
            ProfileScreenContent(
                uiState = ProfileUiState(heroItem = hero, totalHistoryCount = 12, unreadInboxCount = 2),
                navigator = ScreenshotLibraryNavigator,
            )
        }
    }
}

private object ScreenshotLibraryNavigator : LibraryNavigator {
    override fun openAudioWork(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String, queueToken: String?, offlineOnly: Boolean) = Unit

    override fun openVideo(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        offlineOnly: Boolean,
        queueToken: String?,
        startPositionMs: Long?,
        autoplay: Boolean,
    ) = Unit

    override fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean,
        title: String,
        coverUrl: String,
    ) = Unit

    override fun openNovel(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String, notice: String, offlineOnly: Boolean) = Unit

    override fun openNovelReader(
        siteId: SiteId,
        mediaId: String,
        novelUrl: String,
        chapterId: String,
        chapterUrl: String,
        novelTitle: String,
        coverUrl: String,
    ) = Unit

    override fun openReader(
        siteId: SiteId,
        mediaId: String,
        url: String,
        startPage: Int,
        offlineOnly: Boolean,
        queueToken: String?,
    ) = Unit

    override fun openSiteFeed(route: RavenRoute.SiteFeed) = Unit
    override fun openSiteDirectory(siteId: SiteId, section: String) = Unit
    override fun openSiteFunctions(siteId: SiteId) = Unit
    override fun openSiteAccount(siteId: SiteId) = Unit
    override fun openSearch(initialQuery: String?, crossSite: Boolean, sourceSiteId: SiteId?) = Unit

    override fun openSavedSearch(id: String) = Unit
    override fun openShelfDetail(shelfId: String) = Unit
    override fun openSmartShelfDetail(smartShelfId: String) = Unit
    override fun openDownloads(siteId: SiteId?) = Unit
    override fun openFavorites(siteId: SiteId?) = Unit
    override fun openStats() = Unit
    override fun openHistory() = Unit
    override fun openImageFavorites() = Unit
    override fun openSubscriptions(siteId: SiteId?) = Unit
    override fun openGlobalInbox() = Unit
    override fun openLocalLibrary() = Unit
    override fun openSettings() = Unit
    override fun openTagDictionary() = Unit
    override fun openStorageHealth() = Unit
    override fun openLanSync() = Unit
    override fun openBackupRestore() = Unit
    override fun navigateBack() = Unit
}
