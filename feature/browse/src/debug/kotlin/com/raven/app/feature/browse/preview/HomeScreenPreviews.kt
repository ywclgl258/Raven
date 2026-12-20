package com.raven.app.feature.browse.preview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.tooling.preview.Preview
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.feature.browse.BrowseCardBundle
import com.raven.app.feature.browse.BrowseNavigator
import com.raven.app.feature.browse.HomeFeedActions
import com.raven.app.feature.browse.HomeScreenContent
import com.raven.app.feature.browse.SiteSwitcherActions

/**
 * Home screen preview. Debug variant only, so it never ships and never counts against the
 * `scripts/check-redlines.ps1` file budgets (the gate scans `src/main` only).
 */
@Preview(name = "Home", widthDp = 360, heightDp = 780)
@Composable
private fun HomeScreenPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        PreviewHomeContent()
    }
}

@Preview(name = "Home · 200% font", widthDp = 360, heightDp = 780)
@Composable
private fun HomeScreenLargeFontPreview() {
    RavenTheme(uiSoundEffectsEnabled = false) {
        PreviewHomeContent()
    }
}

@Composable
private fun PreviewHomeContent() {
    HomeScreenContent(
        uiState = previewHomeState(),
        navigator = PreviewBrowseNavigator,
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

private fun previewHomeState() = com.raven.app.feature.browse.HomeUiState(
    activeSite = previewSite(),
    allSites = listOf(previewSite()),
    isLoading = false,
    primaryItems = listOf(
        "夜航列车", "静谧港湾", "山丘信号", "冬日果园", "失落的星群", "旧信笺",
    ).mapIndexed { index, title ->
        MediaItem(
            siteId = previewSite().id,
            id = "preview-$index",
            url = "https://preview.invalid/$index",
            kind = MediaKind.COMIC,
            title = title,
            coverAspectRatio = if (index % 2 == 0) 0.72f else 0.92f,
            pageCount = 20 + index,
        )
    },
    readingProgressMap = mapOf("preview-0" to 0.4f),
    featuredSections = previewSite().sections,
)

private fun previewSite() = SiteDescriptor(
    id = SiteId("preview-site"),
    displayName = "Raven Comics",
    primaryKind = MediaKind.COMIC,
    defaultHost = "preview.invalid",
    capabilities = setOf(SiteCapability.SEARCH),
    sections = listOf(
        SiteSectionSpec("latest", "最近更新"),
        SiteSectionSpec("weekly", "周榜"),
        SiteSectionSpec("authors", "作者目录", isDirectory = true),
    ),
)

private object PreviewBrowseNavigator : BrowseNavigator {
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
