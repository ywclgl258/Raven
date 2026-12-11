package com.raven.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.download.OfflineAutoCleanup
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Checks for library updates, backs up opted-in libraries, and prunes stale data every 12 hours. */
class RavenBackgroundMaintenanceWorker(
    appContext: Context,
    params: WorkerParameters,
    private val sources: BackgroundMaintenanceSources,
    private val targets: BackgroundMaintenanceTargets,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(targets.dispatchers.io) {
        val settings = runStep("Settings read") { sources.preferencesRepository.currentSettings() }
        val plan = planBackgroundMaintenance(settings)
        val discovered = if (plan.runSubscriptionSync && settings != null) {
            val subscriptionSync = runStep("Subscription sync") { sources.subscriptionSyncRunner.syncAll() }
            val series = runStep("Series follow sync") { sources.seriesFollowSyncRunner.syncAll() }
            runStep("Series auto-cache") {
                SeriesAutoCache(applicationContext, sources.subscriptions, targets.downloads, targets.storage, targets.privateLibrary)
                    .enqueueUnread(settings.seriesAutoCacheCount)
            }
            (subscriptionSync?.newlyDiscoveredCount ?: 0) + (series?.newlyDiscoveredCount ?: 0)
        } else {
            0
        }

        if (plan.runWebDavSync) {
            runStep("WebDAV auto-sync") { targets.webDavSyncClient.runAutoSync(targets.webDavCredentialStore) }
        }
        if (plan.runLocalCleanup) {
            runStep("Update inbox prune") { sources.updateInboxDao.prune(UpdateInboxDao.MAX_INBOX_ITEMS) }
            runStep("Offline auto-cleanup") { targets.offlineCleanup.run() }
            runStep("Temp cache trim") { pruneAppTempCaches(applicationContext) }
        }
        if (discovered > 0 && plan.runSubscriptionSync) {
            runStep("Update notification") { notifyAboutUpdates() }
        }
        Result.success()
    }

    private suspend fun notifyAboutUpdates() {
        val settings = sources.preferencesRepository.currentSettings()
        if (!settings.updateNotificationsEnabled) return
        val unread = sources.subscriptions.observeUnreadCount(includeUnlocked = false).first()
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
