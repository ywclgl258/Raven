package com.raven.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation.NavHostController
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.browse.BrowseNavigator
import com.raven.app.feature.library.LibraryNavigator
import com.raven.app.feature.player.PlayerLaunchArgs

@Composable
internal fun rememberRavenBrowseNavigator(
    navController: NavHostController,
    hostActions: MainActivityHostActions,
    openSearchRoute: (String?, Boolean, SiteId?) -> Unit,
    navigateReaderRoute: (RavenRoute.Reader) -> Unit,
    onToggleSafeCoverMode: (() -> Unit)? = null,
): BrowseNavigator = remember(navController, hostActions, openSearchRoute, navigateReaderRoute, onToggleSafeCoverMode) {
        object : BrowseNavigator {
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
            ) {
                navController.navigate(
                    RavenRoute.AudioWork(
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

            override fun openGallery(siteId: SiteId, mediaId: String, url: String) {
                navController.navigate(
                    RavenRoute.GalleryDetail(siteId = siteId.value, mediaId = mediaId, url = url),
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
                        startPage = startPage.coerceAtLeast(1),
                        offlineOnly = offlineOnly,
                    ),
                )
            }

            override fun openSiteFeed(route: RavenRoute.SiteFeed) {
                navController.navigate(route) { launchSingleTop = true }
            }

            override fun openSiteDirectory(siteId: SiteId, section: String) {
                navController.navigate(
                    RavenRoute.SiteDirectory(siteId = siteId.value, section = section),
                ) {
                    launchSingleTop = true
                }
            }

            override fun openSiteFunctions(siteId: SiteId) {
                navController.navigate(RavenRoute.SiteFunctions(siteId = siteId.value)) {
                    launchSingleTop = true
                }
            }

            override fun openSearch(initialQuery: String?, crossSite: Boolean, sourceSiteId: SiteId?) {
                openSearchRoute(initialQuery, crossSite, sourceSiteId)
            }

            override fun openSiteAccount(siteId: SiteId) {
                navController.navigate(RavenRoute.SiteAccount(siteId = siteId.value)) {
                    launchSingleTop = true
                }
            }

            override fun openSiteChallenge(siteId: SiteId, targetUrl: String?) {
                hostActions.launchChallengeVerification(siteId, targetUrl)
            }

            override fun openBlockedTerms(siteId: SiteId) {
                navController.navigate(RavenRoute.BlockedTerms(siteId = siteId.value)) {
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
                onToggleSafeCoverMode?.invoke()
            }

            override fun navigateBack() {
                navController.popBackStack()
            }
        }
    }

@Composable
internal fun rememberRavenLibraryNavigator(
    navController: NavHostController,
    hostActions: MainActivityHostActions,
    openSearchRoute: (String?, Boolean, SiteId?) -> Unit,
    navigateReaderRoute: (RavenRoute.Reader) -> Unit,
): LibraryNavigator = remember(navController, hostActions, openSearchRoute, navigateReaderRoute) {
        object : LibraryNavigator {
            override fun openVideo(
                siteId: SiteId,
                mediaId: String,
                url: String,
                title: String,
                coverUrl: String,
                offlineOnly: Boolean,
                queueToken: String?,
                startPositionMs: Long?,
            ) {
                hostActions.launchPlayer(
                    PlayerLaunchArgs(
                        siteId = siteId,
                        mediaId = mediaId,
                        url = url,
                        title = title,
                        coverUrl = coverUrl,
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
            ) {
                navController.navigate(
                    RavenRoute.AudioWork(
                        siteId = siteId.value,
                        mediaId = mediaId,
                        url = url,
                        title = title,
                        coverUrl = coverUrl,
                        queueToken = queueToken,
                    ),
                ) {
                    launchSingleTop = true
                }
            }

            override fun openGallery(siteId: SiteId, mediaId: String, url: String) {
                navController.navigate(
                    RavenRoute.GalleryDetail(siteId = siteId.value, mediaId = mediaId, url = url),
                )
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
                        startPage = startPage.coerceAtLeast(1),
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

            override fun openBlockedTerms(siteId: SiteId) {
                navController.navigate(RavenRoute.BlockedTerms(siteId = siteId.value)) {
                    launchSingleTop = true
                }
            }

            override fun openSearch(initialQuery: String?, crossSite: Boolean, sourceSiteId: SiteId?) {
                openSearchRoute(initialQuery, crossSite, sourceSiteId)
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
    }
