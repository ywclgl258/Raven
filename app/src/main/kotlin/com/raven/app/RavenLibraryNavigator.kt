package com.raven.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation.NavHostController
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.library.LibraryNavigator
import com.raven.app.feature.library.openMedia
import com.raven.app.feature.player.PlayerLaunchArgs

@Composable
internal fun rememberRavenLibraryNavigator(
    navController: NavHostController,
    hostActions: MainActivityHostActions,
    openSearchRoute: (RavenRoute.Search) -> Unit,
    navigateReaderRoute: (RavenRoute.Reader) -> Unit,
): LibraryNavigator = remember(navController, hostActions, openSearchRoute, navigateReaderRoute) {
    RavenLibraryNavigator(navController, hostActions, openSearchRoute, navigateReaderRoute)
}

@Suppress("TooManyFunctions")
private class RavenLibraryNavigator(
    private val navController: NavHostController,
    private val hostActions: MainActivityHostActions,
    private val openSearchRoute: (RavenRoute.Search) -> Unit,
    private val navigateReaderRoute: (RavenRoute.Reader) -> Unit,
) : LibraryNavigator {
    override suspend fun deliverQueueLaunch(item: MediaItem, offlineOnly: Boolean, queueToken: String): Boolean {
        if (item.kind.isVideo) {
            return hostActions.launchQueuedPlayer(
                PlayerLaunchArgs.fromMediaItem(item, offlineOnly = offlineOnly || item.siteId.isLocal, queueToken = queueToken),
            )
        }
        if (offlineOnly && item.kind.isAudio) return false
        return hostActions.deliverQueuedMedia(item.siteId, item.id) {
            openMedia(item, offlineOnly = offlineOnly, queueToken = queueToken)
        }
    }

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
    ) {
        hostActions.launchPlayer(
            PlayerLaunchArgs(
                siteId = siteId,
                mediaId = mediaId,
                url = url,
                title = title,
                coverUrl = coverUrl,
                autoplay = autoplay,
                offlineOnly = offlineOnly,
                queueToken = queueToken,
                startPositionMs = startPositionMs,
            ),
        )
    }

    override fun openAudioWork(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        queueToken: String?,
        offlineOnly: Boolean,
    ) {
        navController.navigate(
            RavenRoute.AudioWork(
                siteId = siteId.value,
                mediaId = mediaId,
                url = url,
                title = title,
                coverUrl = coverUrl,
                queueToken = queueToken,
                offlineOnly = offlineOnly,
            ),
        ) {
            launchSingleTop = true
        }
    }

    override fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean,
        title: String,
        coverUrl: String,
    ) {
        navController.navigate(
            RavenRoute.GalleryDetail(
                siteId = siteId.value,
                mediaId = mediaId,
                url = url,
                offlineOnly = offlineOnly,
                title = title,
                coverUrl = coverUrl,
            ),
        )
    }

    override fun openNovel(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        notice: String,
        offlineOnly: Boolean,
    ) {
        navController.navigate(
            RavenRoute.NovelDetail(
                siteId = siteId.value,
                mediaId = mediaId,
                url = url,
                title = title,
                coverUrl = coverUrl,
                notice = notice,
                offlineOnly = offlineOnly,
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
        queueToken: String?,
    ) {
        navigateReaderRoute(
            RavenRoute.Reader(
                siteId = siteId.value,
                mediaId = mediaId,
                url = url,
                startPage = startPage,
                offlineOnly = offlineOnly,
                queueToken = queueToken,
            ),
        )
    }

    override fun openSiteFeed(route: RavenRoute.SiteFeed) {
        navController.navigate(route)
    }

    override fun openSiteDirectory(siteId: SiteId, section: String) {
        navController.navigate(
            RavenRoute.SiteDirectory(siteId = siteId.value, section = section),
        )
    }

    override fun openSiteFunctions(siteId: SiteId) {
        navController.navigate(RavenRoute.SiteFunctions(siteId = siteId.value)) {
            launchSingleTop = true
        }
    }

    override fun openSiteAccount(siteId: SiteId) {
        navController.navigate(RavenRoute.SiteAccount(siteId = siteId.value)) {
            launchSingleTop = true
        }
    }

    override fun openSiteChallenge(siteId: SiteId, targetUrl: String?) {
        hostActions.launchChallengeVerification(siteId, targetUrl)
    }

    override fun openSearch(initialQuery: String?, crossSite: Boolean, sourceSiteId: SiteId?) {
        openSearchRoute(RavenRoute.Search(initialQuery, crossSite, sourceSiteId?.value))
    }

    override fun openSavedSearch(id: String) {
        openSearchRoute(RavenRoute.Search(savedSearchId = id))
    }

    override fun openShelfDetail(shelfId: String) {
        navController.navigate(RavenRoute.ShelfDetail(shelfId = shelfId))
    }

    override fun openSmartShelfDetail(smartShelfId: String) {
        navController.navigate(RavenRoute.SmartShelfDetail(smartShelfId = smartShelfId))
    }

    override fun openDownloads(siteId: SiteId?) {
        navController.navigate(RavenRoute.Downloads(siteId = siteId?.value)) {
            launchSingleTop = true
        }
    }

    override fun openFavorites(siteId: SiteId?) {
        navController.navigate(
            RavenRoute.Favorites(siteId = siteId?.value),
        ) {
            launchSingleTop = true
        }
    }

    override fun openStats() {
        navController.navigate(RavenRoute.Stats) { launchSingleTop = true }
    }

    override fun openHistory() {
        navController.navigate(RavenRoute.History) { launchSingleTop = true }
    }

    override fun openImageFavorites() {
        navController.navigate(RavenRoute.ImageFavorites) { launchSingleTop = true }
    }

    override fun openSubscriptions(siteId: SiteId?) {
        navController.navigate(RavenRoute.Subscriptions(siteId = siteId?.value)) {
            launchSingleTop = true
        }
    }

    override fun openGlobalInbox() {
        navController.navigate(RavenRoute.GlobalInbox) { launchSingleTop = true }
    }

    override fun openLocalLibrary() {
        navController.navigate(RavenRoute.LocalLibrary) { launchSingleTop = true }
    }

    override fun openSettings() {
        navController.navigate(RavenRoute.Settings()) { launchSingleTop = true }
    }

    override fun openSiteAccounts() {
        navController.navigate(RavenRoute.Settings(section = "accounts")) { launchSingleTop = true }
    }

    override fun openTagDictionary() {
        navController.navigate(RavenRoute.TagDictionary) { launchSingleTop = true }
    }

    override fun openStorageHealth() {
        navController.navigate(RavenRoute.StorageHealth) { launchSingleTop = true }
    }

    override fun openLanSync() {
        navController.navigate(RavenRoute.LanSync) { launchSingleTop = true }
    }

    override fun openBackupRestore() {
        navController.navigate(RavenRoute.BackupRestore()) { launchSingleTop = true }
    }

    override fun navigateBack() {
        navController.popBackStack()
    }
}
