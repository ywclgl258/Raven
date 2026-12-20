package com.raven.app.feature.library.preview

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.feature.library.LibraryHubContentSlots
import com.raven.app.feature.library.LibraryHubScreenContent
import com.raven.app.feature.library.LibraryHubShelfActions
import com.raven.app.feature.library.LibraryHubTopBarStates
import com.raven.app.feature.library.LibraryNavigator

/**
 * Library hub preview. Debug variant only; never ships and stays outside the redline file budgets.
 */
@Preview(name = "Library hub", widthDp = 360, heightDp = 780)
@Composable
private fun LibraryHubPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        LibraryHubScreenContent(
            uiState = previewHubState(),
            navigator = PreviewLibraryNavigator,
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

private fun previewHubState() = com.raven.app.feature.library.LibraryHubUiState(
    selectedTab = com.raven.app.feature.library.LibraryHubTab.SHELVES,
    historyCount = 12,
    favoriteCount = 28,
    completedDownloadCount = 8,
    completedDownloadBytes = 48L * 1024 * 1024,
    activeDownloadCount = 2,
    unreadInboxCount = 3,
    watchLaterItems = listOf("夜航列车", "旧信笺", "冬日果园").mapIndexed { index, title ->
        ShelfItem(
            shelfId = Shelf.WATCH_LATER_ID,
            siteId = SiteId("preview-site"),
            mediaId = "preview-$index",
            url = "https://preview.invalid/$index",
            kind = MediaKind.COMIC,
            title = title,
            pageCount = 24 + index,
        )
    },
    shelves = listOf(
        ShelfWithSummary(Shelf("weekend", "周末阅读", note = "短篇集", isPinned = true), 6, 2),
        ShelfWithSummary(Shelf("archive", "旅行日记"), 4, 1),
    ),
    siteLabels = mapOf(SiteId("preview-site") to "Raven Comics"),
)

private object PreviewLibraryNavigator : LibraryNavigator {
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
