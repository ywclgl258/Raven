package com.raven.app

import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.settings.SettingsNavigator
import java.io.File

internal object TestSettingsNavigator : SettingsNavigator {
    override fun openSiteFunctions(siteId: SiteId) = Unit
    override fun openSiteAccount(siteId: SiteId) = Unit
    override fun openSiteFeed(route: RavenRoute.SiteFeed) = error("Unexpected feed")
    override fun openTagDictionary() = Unit
    override fun openBackupRestore() = Unit
    override fun openLanSync() = Unit
    override fun openFeedback() = Unit
    override fun openStorageMigration() = Unit
    override fun openStorageHealth() = Unit
    override fun openDuplicateScanner() = Unit
    override fun launchWebViewAuth(siteId: SiteId) = Unit
    override fun openAppUpdateInstaller(apkFile: File) = Unit
    override fun navigateBack() = Unit
}
