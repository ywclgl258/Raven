package com.raven.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.navigation.NavHostController
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.browse.BrowseNavigator
import com.raven.app.feature.player.PlayerLaunchArgs

@Composable
internal fun rememberRavenBrowseNavigator(
    navController: NavHostController,
    hostActions: MainActivityHostActions,
    openSearchRoute: (RavenRoute.Search) -> Unit,
    navigateReaderRoute: (RavenRoute.Reader) -> Unit,
    onToggleSafeCoverMode: State<(() -> Unit)?>,
): BrowseNavigator = remember(navController, hostActions, openSearchRoute, navigateReaderRoute, onToggleSafeCoverMode) {
    RavenBrowseNavigator(navController, hostActions, openSearchRoute, navigateReaderRoute, onToggleSafeCoverMode)
}

private class RavenBrowseNavigator(
    private val navController: NavHostController,
    private val hostActions: MainActivityHostActions,
    private val openSearchRoute: (RavenRoute.Search) -> Unit,
    private val navigateReaderRoute: (RavenRoute.Reader) -> Unit,
    private val onToggleSafeCoverMode: State<(() -> Unit)?>,
) : BrowseNavigator {
    override fun openAccountWatchLaterVideo(item: MediaItem, authEpoch: Long) {
        hostActions.launchPlayer(PlayerLaunchArgs.fromMediaItem(item).fromAccountWatchLater(authEpoch))
    }

    override fun openVideo(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
    ) {
        hostActions.launchPlayer(
            PlayerLaunchArgs(
                siteId = siteId,
                mediaId = mediaId,
                url = url,
                title = title,
                coverUrl = coverUrl,
            ),
        )
    }

    override fun openAudioWork(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        showDownloadOptions: Boolean,
    ) {
        navController.navigate(
            RavenRoute.AudioWork(
                siteId = siteId.value,
                mediaId = mediaId,
                url = url,
                title = title,
                coverUrl = coverUrl,
                showDownloadOptions = showDownloadOptions,
            ),
        ) {
            launchSingleTop = true
        }
    }

    override fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
    ) {
        navController.navigate(
            RavenRoute.GalleryDetail(
                siteId = siteId.value,
                mediaId = mediaId,
                url = url,
                title = title,
                coverUrl = coverUrl,
            ),
        ) {
            launchSingleTop = true
        }
    }

    override fun openNovel(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        notice: String,
    ) {
        navController.navigate(
            RavenRoute.NovelDetail(
                siteId = siteId.value,
                mediaId = mediaId,
                url = url,
                title = title,
                coverUrl = coverUrl,
                notice = notice,
            ),
        ) {
            launchSingleTop = true
        }
    }

    override fun openNovelReader(
        siteId: SiteId,
        mediaId: String,
        novelUrl: String,
        chapterId: String,
        chapterUrl: String,
        novelTitle: String,
        coverUrl: String,
    ) {
        navController.navigate(
            RavenRoute.NovelReader(
                siteId = siteId.value,
                mediaId = mediaId,
                novelUrl = novelUrl,
                chapterId = chapterId,
                chapterUrl = chapterUrl,
                novelTitle = novelTitle,
                coverUrl = coverUrl,
            ),
        ) {
            launchSingleTop = true
        }
    }

    override fun openReader(
        siteId: SiteId,
        mediaId: String,
        url: String,
        startPage: Int,
        offlineOnly: Boolean,
    ) {
        navigateReaderRoute(
            RavenRoute.Reader(
                siteId = siteId.value,
                mediaId = mediaId,
                url = url,
                startPage = startPage,
                offlineOnly = offlineOnly,
            ),
        )
    }

    override fun openSiteFeed(route: RavenRoute.SiteFeed) {
        navController.navigate(route) { launchSingleTop = true }
    }

    override fun openSiteDirectory(siteId: SiteId, section: String) =
        openSiteDirectory(RavenRoute.SiteDirectory(siteId.value, section))

    override fun openSiteDirectory(route: RavenRoute.SiteDirectory) {
        navController.navigate(route) { launchSingleTop = true }
    }

    override fun openSiteFunctions(siteId: SiteId) {
        navController.navigate(RavenRoute.SiteFunctions(siteId = siteId.value)) {
            launchSingleTop = true
        }
    }

    override fun openHomeSearch(sourceSiteId: SiteId?, mediaKind: MediaKind?, initialQuery: String?) {
        openSearchRoute(RavenRoute.Search(initialQuery, sourceSiteId = sourceSiteId?.value, initialMediaKind = mediaKind?.name))
    }

    override fun openSearch(initialQuery: String?, crossSite: Boolean, sourceSiteId: SiteId?) {
        openSearchRoute(RavenRoute.Search(initialQuery, crossSite, sourceSiteId?.value))
    }

    override fun openSiteAccount(siteId: SiteId) = openAccount(siteId, openFolders = false)

    override fun openSiteAccountFolders(siteId: SiteId) = openAccount(siteId, openFolders = true)

    private fun openAccount(siteId: SiteId, openFolders: Boolean) {
        navController.navigate(RavenRoute.SiteAccount(siteId = siteId.value, openFolders = openFolders)) {
            launchSingleTop = true
        }
    }

    override fun openSiteChallenge(siteId: SiteId, targetUrl: String?) {
        hostActions.launchChallengeVerification(siteId, targetUrl)
    }

    override fun openFavorites(siteId: SiteId?) {
        navController.navigate(
            RavenRoute.Favorites(siteId = siteId?.value),
        ) {
            launchSingleTop = true
        }
    }

    override fun openHistory() {
        navController.navigate(RavenRoute.History) { launchSingleTop = true }
    }

    override fun openDownloads(siteId: SiteId?) {
        navController.navigate(RavenRoute.Downloads(siteId = siteId?.value)) {
            launchSingleTop = true
        }
    }

    override fun openSubscriptions(siteId: SiteId?) {
        navController.navigate(RavenRoute.Subscriptions(siteId = siteId?.value)) {
            launchSingleTop = true
        }
    }

    override fun openSettings() {
        navController.navigate(RavenRoute.Settings()) { launchSingleTop = true }
    }

    override fun openNetworkDiagnostics(siteId: SiteId) {
        navController.navigate(RavenRoute.Settings(diagnosticsSiteId = siteId.value)) { launchSingleTop = true }
    }

    override fun toggleSafeCoverMode() {
        onToggleSafeCoverMode.value?.invoke()
    }

    override fun navigateBack() {
        navController.popBackStack()
    }
}
