package com.raven.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.ListenableWorker
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.dao.UpdateInboxDao
import com.raven.app.core.database.model.AppSettings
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
        val (plan, retry) = maintenancePolicy(settings)
        val (newSubscriptions, newSeries) = if (plan.runSubscriptionSync && settings != null) {
            val subscriptionSync = runStep("Subscription sync") { sources.subscriptionSyncRunner.syncAll() }
            val series = runStep("Series follow sync") { sources.seriesFollowSyncRunner.syncAll() }
            runStep("Series auto-cache") {
                SeriesAutoCache(applicationContext, sources.subscriptions, targets.downloads, targets.storage, targets.privateLibrary)
                    .enqueueUnread(settings.seriesAutoCacheCount)
            }
            (subscriptionSync?.newlyDiscoveredCount ?: 0) to (series?.newlyDiscoveredCount ?: 0)
        } else {
            0 to 0
        }

        if (plan.runWebDavSync) {
            runStep("WebDAV auto-sync") { targets.webDavSyncClient.runAutoSync(targets.webDavCredentialStore) }
        }
        if (plan.runLocalCleanup) {
            runStep("Update inbox prune") { sources.pruneInbox(UpdateInboxDao.MAX_INBOX_ITEMS) }
            runStep("Offline auto-cleanup") { targets.offlineCleanup.run() }
            runStep("Temp cache trim") { pruneAppTempCaches(applicationContext) }
        }
        runStep("Update notification") {
            if (RavenUpdateNotifications.shouldReadSettings(newSubscriptions, newSeries)) {
                notifyAboutUpdates()
            }
        }
        if (retry) Result.retry() else Result.success()
    }

    private suspend fun notifyAboutUpdates() {
        val settings = sources.preferencesRepository.currentSettings()
        val redact = RavenUpdateNotifications.visibility(settings).redact ?: return
        val unread = sources.subscriptions.observeUnreadCount(includeUnlocked = false).first()
        RavenUpdateNotifications.post(applicationContext, unread, redact)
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

        fun schedulePeriodic(context: Context) {
            schedulePeriodicMaintenance(context, WORK_NAME, RavenBackgroundMaintenanceWorker::class.java)
        }


        internal fun pruneAppTempCaches(
            context: Context,
            nowMs: Long = System.currentTimeMillis(),
        ) {
            val cutoff = checkNotNull(RustParsers.request(727, {
                text("CUTOFF")
                long(nowMs)
            }) { long() }) { "Rust op 727 unavailable" }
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

internal fun schedulePeriodicMaintenance(
    context: Context,
    name: String,
    worker: Class<out ListenableWorker>,
): Operation {
    val (request, policy) = checkNotNull(RustParsers.request(727, { text("PERIODIC") }) {
        val intervalMs = long()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.valueOf(text()))
            .setRequiresBatteryNotLow(flag())
            .build()
        PeriodicWorkRequest.Builder(worker, intervalMs, TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.valueOf(text()), long(), TimeUnit.MILLISECONDS)
            .build() to ExistingPeriodicWorkPolicy.valueOf(text())
    }) { "Rust op 727 unavailable" }
    return WorkManager.getInstance(context).enqueueUniquePeriodicWork(name, policy, request)
}

internal fun cancelPeriodicMaintenance(
    context: Context,
    name: String,
): Operation = WorkManager.getInstance(context).cancelUniqueWork(name)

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
internal fun planBackgroundMaintenance(settings: AppSettings?): MaintenanceExecutionPlan =
    maintenancePolicy(settings).first

private fun maintenancePolicy(settings: AppSettings?): Pair<MaintenanceExecutionPlan, Boolean> =
    checkNotNull(RustParsers.request(727, {
        text("MAINTENANCE")
        flag(settings != null)
        flag(settings?.incognitoMode == true)
        flag(settings?.backgroundSubscriptionSync == true)
    }) {
        MaintenanceExecutionPlan(
            runSubscriptionSync = flag(),
            runWebDavSync = flag(),
            runLocalCleanup = flag(),
        ) to flag()
    }) { "Rust op 727 unavailable" }
