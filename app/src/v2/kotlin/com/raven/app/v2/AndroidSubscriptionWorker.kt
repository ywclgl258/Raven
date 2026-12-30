package com.raven.app.v2

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.await
import com.raven.app.RavenApplication
import com.raven.app.RavenUpdateNotifications
import com.raven.app.cancelPeriodicMaintenance
import com.raven.app.core.common.log.RavenLog
import com.raven.app.feature.settings.AppLockSessionCoordinator
import com.raven.app.feature.settings.AppLockSessionState
import com.raven.app.schedulePeriodicMaintenance
import com.raven.app.shared.bridge.RavenCoreBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.getKoin

private const val TAG = "RavenV2Subscriptions"
private const val WORK_NAME = "raven_v2_saved_searches"
private val subscriptionTables = setOf(
    "raven_v2_kv", "app_settings", "saved_searches", "update_inbox", "shelves", "shelf_items",
)

/** Keep one OS request for all visible subscriptions. Never put a query or site in WorkManager data. */
internal suspend fun watchSubscriptionWork(context: Context, bridge: RavenCoreBridge) {
    while (true) {
        try {
            var scheduled: Boolean? = null
            bridge.dbInvalidations
                .filter { it.requiresFullRefresh || it.tables.any(subscriptionTables::contains) }
                .map { Unit }
                .onStart { emit(Unit) }
                .conflate()
                .collect {
                    val snapshot = bridge.backgroundInbox()
                    val active = snapshot.follows.isNotEmpty()
                    if (snapshot.unread == 0) RavenUpdateNotifications.dismissSubscriptionReminder(context)
                    if (scheduled == active) return@collect
                    if (active) {
                        schedulePeriodicMaintenance(context, WORK_NAME, AndroidSubscriptionWorker::class.java).await()
                    } else {
                        cancelPeriodicMaintenance(context, WORK_NAME).await()
                    }
                    scheduled = active
                }
            return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            RavenLog.w(TAG, "Unable to reconcile subscriptions: ${error.javaClass.simpleName}")
            delay(30_000L)
        }
    }
}

private val AppLockSessionState.canRefreshSubscriptions: Boolean
    get() = allowsOwnerAccess && !safeCoverMode

class AndroidSubscriptionWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val app = applicationContext as? RavenApplication ?: return@withContext Result.failure()
            if (!app.runtimeReady) return@withContext Result.retry()
            val lock = app.getKoin().get<AppLockSessionCoordinator>()
            if (lock.state.first { it.lockInitialized }.canRefreshSubscriptions) {
                refreshWhileUnlocked(lock)
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            RavenLog.w(TAG, "Subscription worker interrupted: ${error.javaClass.simpleName}")
            Result.retry()
        }
    }

    private suspend fun refreshWhileUnlocked(lock: AppLockSessionCoordinator) = coroutineScope {
        val refresh = launch(start = CoroutineStart.LAZY) { refresh(lock) }
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            lock.state.first { !it.canRefreshSubscriptions }
            refresh.cancel()
        }
        try {
            refresh.join()
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun refresh(lock: AppLockSessionCoordinator) {
        val app = applicationContext
        val bridge = AndroidV2Core.open(app)
        val subscriptions = bridge.backgroundInbox().follows
        if (subscriptions.isEmpty()) return
        val catalog = AndroidV2Core.catalog(app)
        var added = 0
        for (source in subscriptions) {
            currentCoroutineContext().ensureActive()
            if (!lock.state.value.canRefreshSubscriptions || !bridge.backgroundSearchEnabled()) return
            val plugin = catalog[source.siteId] ?: continue
            if (bridge.isIncognito(source.siteId)) continue
            try {
                AndroidV2Core.load(app, bridge, plugin)
                currentCoroutineContext().ensureActive()
                if (!lock.state.value.canRefreshSubscriptions || !bridge.backgroundSearchEnabled()) return
                // Rust resolves this ID again before the request and checks visibility before commit.
                added += bridge.refreshSearch(source.id, background = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RavenLog.w(TAG, "Subscription refresh skipped: ${error.javaClass.simpleName}")
            }
        }
        if (!RavenUpdateNotifications.shouldReadSettings(added, 0)) return
        val unread = bridge.backgroundInbox().unread
        currentCoroutineContext().ensureActive()
        if (lock.state.value.canRefreshSubscriptions && unread > 0) {
            RavenUpdateNotifications.post(app, unread, redact = true, silent = true)
        }
    }
}
