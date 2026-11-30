package com.raven.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.download.OfflineAutoCleanup
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.security.WebDavCredentialStore
import com.raven.app.feature.library.SeriesFollowSyncRunner
import com.raven.app.feature.library.SubscriptionSyncRunner
import com.raven.app.feature.settings.WebDavSyncClient
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Checks for library updates, backs up opted-in libraries, and prunes stale data every 12 hours. */
class RavenBackgroundMaintenanceWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val preferencesRepository: PreferencesRepository by inject()
    private val subscriptionSyncRunner: SubscriptionSyncRunner by inject()
    private val updateInboxDao: UpdateInboxDao by inject()
    private val seriesFollowSyncRunner: SeriesFollowSyncRunner by inject()
    private val subscriptions: SubscriptionRepository by inject()
    private val downloads: DownloadCoordinator by inject()
    private val offlineCleanup: OfflineAutoCleanup by inject()
    private val storage: StorageRootManager by inject()
    private val privateLibrary: PrivateLibraryAccess by inject()
    private val webDavSyncClient: WebDavSyncClient by inject()
    private val webDavCredentialStore: WebDavCredentialStore by inject()
    private val dispatchers: AppDispatchers by inject()

    override suspend fun doWork(): Result = withContext(dispatchers.io) {
        val settings = runStep("Settings read") { preferencesRepository.currentSettings() }
        val plan = planBackgroundMaintenance(settings)
        val discovered = if (plan.runSubscriptionSync && settings != null) {
            val subscriptionSync = runStep("Subscription sync") { subscriptionSyncRunner.syncAll() }
            val series = runStep("Series follow sync") { seriesFollowSyncRunner.syncAll() }
            runStep("Series auto-cache") {
                SeriesAutoCache(applicationContext, subscriptions, downloads, storage, privateLibrary)
                    .enqueueUnread(settings.seriesAutoCacheCount)
            }
            (subscriptionSync?.newlyDiscoveredCount ?: 0) + (series?.newlyDiscoveredCount ?: 0)
        } else {
            0
        }

        if (plan.runWebDavSync) {
            runStep("WebDAV auto-sync") { webDavSyncClient.runAutoSync(webDavCredentialStore) }
        }
        if (plan.runLocalCleanup) {
            runStep("Update inbox prune") { updateInboxDao.prune(UpdateInboxDao.MAX_INBOX_ITEMS) }
            runStep("Offline auto-cleanup") { offlineCleanup.run() }
            runStep("Temp cache trim") { pruneAppTempCaches(applicationContext) }
        }
        if (discovered > 0 && plan.runSubscriptionSync) {
            runStep("Update notification") { notifyAboutUpdates() }
        }
        Result.success()
    }

    private suspend fun notifyAboutUpdates() {
        val settings = preferencesRepository.currentSettings()
        if (!settings.updateNotificationsEnabled) return
        val unread = subscriptions.observeUnreadCount(includeUnlocked = false).first()
        if (unread > 0) {
            RavenUpdateNotifications.post(
                context = applicationContext,
                unreadCount = unread,
                redact = settings.appLockEnabled || settings.incognitoMode || settings.privacyScreenSecure,
            )
        }
    }

    private suspend fun <T> runStep(label: String, action: suspend () -> T): T? = try {
        action()
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        RavenLog.w(TAG, "$label failed")
        null
    }

    companion object {
        private const val TAG: String = "RavenMaintenanceWorker"
        private const val WORK_NAME: String = "raven_periodic_maintenance"
        private const val INTERVAL_HOURS: Long = 12L
        private const val STALE_TEMP_AGE_MS: Long = 24L * 60L * 60L * 1_000L

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<RavenBackgroundMaintenanceWorker>(
                INTERVAL_HOURS,
                TimeUnit.HOURS,
            ).setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        internal fun pruneAppTempCaches(
            context: Context,
            nowMs: Long = System.currentTimeMillis(),
        ) {
            val cutoff = nowMs - STALE_TEMP_AGE_MS
            val exportsDir = File(context.cacheDir, "raven-exports")
            if (exportsDir.isDirectory) {
                exportsDir.listFiles().orEmpty().forEach { entry ->
                    if (entry.lastModified() in 1L until cutoff) {
                        entry.deleteRecursively()
                    }
                }
            }
            val tmpFiles = context.cacheDir.listFiles().orEmpty()
            tmpFiles.forEach { file ->
                if (file.isFile &&
                    file.name.endsWith(".tmp", ignoreCase = true) &&
                    file.lastModified() in 1L until cutoff
                ) {
                    file.delete()
                }
            }
        }
    }
}

internal data class MaintenanceExecutionPlan(
    val runSubscriptionSync: Boolean,
    val runWebDavSync: Boolean,
    val runLocalCleanup: Boolean,
)

/**
 * Decides which periodic maintenance tasks may execute under current privacy settings:
 * when `incognitoMode` is active, network-facing subscription/series sync, auto-caching, and
 * WebDAV cloud sync are skipped while non-sensitive local pruning and `OfflineAutoCleanup` still run.
 */
internal fun planBackgroundMaintenance(settings: AppSettings?): MaintenanceExecutionPlan {
    val incognito = settings?.incognitoMode == true
    return MaintenanceExecutionPlan(
        runSubscriptionSync = !incognito && settings?.backgroundSubscriptionSync == true,
        runWebDavSync = !incognito && settings != null,
        runLocalCleanup = true,
    )
}
