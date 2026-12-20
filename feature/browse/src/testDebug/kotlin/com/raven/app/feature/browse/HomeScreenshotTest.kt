package com.raven.app.feature.browse

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.testing.screenshot.RavenScreenshotTest
import com.raven.app.testing.screenshot.ScreenshotViewport

class HomeScreenshotTest : RavenScreenshotTest() {
    override fun render(viewport: ScreenshotViewport) {
        val site = SiteDescriptor(
            id = SiteId("screenshot-library"),
            displayName = "Raven Comics",
            primaryKind = MediaKind.COMIC,
            defaultHost = "screenshot.invalid",
            capabilities = setOf(SiteCapability.SEARCH),
            sections = listOf(
                SiteSectionSpec("latest", "最近更新"),
                SiteSectionSpec("weekly", "周榜"),
                SiteSectionSpec("authors", "作者目录", isDirectory = true),
            ),
        )
        val titles = listOf(
            "The Paper Observatory", "Night Train", "Quiet Harbor", "Signal Hill",
            "The Atlas Room", "Winter Orchard", "Lost Constellations", "The Last Postcard",
        )
        val comics = titles.mapIndexed { index, title ->
            MediaItem(
                siteId = site.id,
                id = "comic-$index",
                url = "https://screenshot.invalid/comics/$index",
                kind = MediaKind.COMIC,
                title = title,
                coverAspectRatio = if (index % 2 == 0) 0.72f else 0.92f,
                pageCount = 20 + index,
            )
        }
        val state = HomeUiState(
            activeSite = site,
            allSites = listOf(site),
            isLoading = false,
            primaryItems = comics,
            readingProgressMap = mapOf(comics.first().id to 0.4f),
            featuredSections = site.sections,
        )

        capture("home", viewport, "gallery_masonry_grid", {
            compose.onNodeWithText("全部频道").assertIsDisplayed()
            compose.onNodeWithText(titles.first(), useUnmergedTree = true).assertIsDisplayed()
        }) {
            HomeScreenContent(
                uiState = state,
                navigator = ScreenshotBrowseNavigator,
                switcher = SiteSwitcherActions(),
                cards = BrowseCardBundle(),
                feed = HomeFeedActions(
                    onOpenSiteSwitcher = {},
                    onRefresh = {},
                    onLoadNextPage = {},
                    onDismissTutorial = {},
                    onDismissRestoredPosition = {},
                    onItemLongClick = {},
                    onSaveBrowsePosition = { _, _, _ -> },
                    onSelectLanguage = {},
                    onToggleWatchLater = {},
                ),
                showSiteSwitcher = rememberSaveable { mutableStateOf(false) },
                actionTargetItem = remember { mutableStateOf<MediaItem?>(null) },
            )
        }
    }
}

internal object ScreenshotBrowseNavigator : BrowseNavigator {
    override fun openAudioWork(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String, showDownloadOptions: Boolean) = Unit

    override fun openVideo(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) = Unit
    override fun openGallery(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) = Unit
    override fun openNovel(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String, notice: String) = Unit
    override fun openNovelReader(
        siteId: SiteId,
        mediaId: String,
        novelUrl: String,
        chapterId: String,
        chapterUrl: String,
        novelTitle: String,
        coverUrl: String,
    ) = Unit
    override fun openReader(siteId: SiteId, mediaId: String, url: String, startPage: Int, offlineOnly: Boolean) = Unit
    override fun openSiteFeed(route: RavenRoute.SiteFeed) = Unit
    override fun openSiteDirectory(siteId: SiteId, section: String) = Unit
    override fun openSiteFunctions(siteId: SiteId) = Unit
    override fun openSearch(initialQuery: String?, crossSite: Boolean, sourceSiteId: SiteId?) = Unit
    override fun openSiteAccount(siteId: SiteId) = Unit
    override fun openFavorites(siteId: SiteId?) = Unit
    override fun openHistory() = Unit
    override fun openDownloads(siteId: SiteId?) = Unit
    override fun openSubscriptions(siteId: SiteId?) = Unit
    override fun openSettings() = Unit
    override fun navigateBack() = Unit
}
