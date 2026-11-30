package com.raven.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation.NavHostController
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.settings.SettingsNavigator
import java.io.File

@Composable
internal fun rememberSettingsNavigator(
    navController: NavHostController,
    hostActions: MainActivityHostActions,
): SettingsNavigator = remember(navController, hostActions) {
        object : SettingsNavigator {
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

            override fun openBlockedTerms(siteId: SiteId) {
                navController.navigate(RavenRoute.BlockedTerms(siteId = siteId.value)) {
                    launchSingleTop = true
                }
            }

            override fun openTagDictionary() {
                navController.navigate(RavenRoute.TagDictionary) { launchSingleTop = true }
            }

            override fun openBackupRestore() {
                navController.navigate(RavenRoute.BackupRestore()) { launchSingleTop = true }
            }

            override fun openWebDav() {
                navController.navigate(RavenRoute.BackupRestore(showWebDav = true)) { launchSingleTop = true }
            }

            override fun openLanSync() {
                navController.navigate(RavenRoute.LanSync) { launchSingleTop = true }
            }

            override fun openFeedback() {
                navController.navigate(RavenRoute.Feedback) { launchSingleTop = true }
            }

            override fun openStorageMigration() {
                navController.navigate(RavenRoute.StorageMigration) { launchSingleTop = true }
            }

            override fun openStorageHealth() {
                navController.navigate(RavenRoute.StorageHealth) { launchSingleTop = true }
            }

            override fun openDuplicateScanner() {
                navController.navigate(RavenRoute.DuplicateScanner) { launchSingleTop = true }
            }

            override fun launchWebViewAuth(siteId: SiteId) {
                hostActions.launchWebViewAuth(siteId)
            }

            override fun launchChallengeVerification(siteId: SiteId, targetUrl: String?) {
                hostActions.launchChallengeVerification(siteId, targetUrl)
            }

            override fun openAppUpdateInstaller(apkFile: File) {
                hostActions.openAppUpdateInstaller(apkFile)
            }

            override fun navigateBack() {
                navController.popBackStack()
            }
        }
    }
