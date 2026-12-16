package com.raven.app.feature.settings

import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Decoupled navigation and platform activity callback contract for `:feature:settings`.
 * `:app` wires this to Type-Safe Navigation Compose (`NavController`), `SiteAuthActivity`,
 * and APK installer handoff.
 */
interface SettingsNavigator {
    fun openSiteFunctions(siteId: SiteId)

    fun openSiteAccount(siteId: SiteId)

    fun openSiteFeed(route: RavenRoute.SiteFeed)

    fun openTagDictionary()

    fun openBackupRestore()

    fun openWebDav() = openBackupRestore()

    fun openLanSync()

    fun openFeedback()

    fun openStorageMigration()

    fun openStorageHealth()

    fun openDuplicateScanner()

    fun launchWebViewAuth(siteId: SiteId)

    /** Strategy C1: opens visible human challenge verification for sites declaring `CHALLENGE_VERIFICATION`. */
    fun launchChallengeVerification(siteId: SiteId, targetUrl: String? = null) {}

    fun openAppUpdateInstaller(apkFile: File)

    fun navigateBack()
}

object SettingsExportDefaults {
    const val BACKUP_MIME_TYPE: String = "application/octet-stream"
    const val BACKUP_FILE_EXTENSION: String = ".rvnbk"

    fun defaultBackupFileName(timestampMs: Long = System.currentTimeMillis()): String {
        val formatter = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
        return "raven-backup-${formatter.format(Date(timestampMs))}$BACKUP_FILE_EXTENSION"
    }
}
