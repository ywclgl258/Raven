package com.raven.app.core.media.download

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.R
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.network.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

/**
 * Dedicated `dataSync` foreground [Service] driving [GalleryDownloadEngine] with bounded
 * `PARTIAL_WAKE_LOCK`, throttled progress notification updates, and API 35 `onTimeout` graceful pause.
 */
class GalleryDownloadService : Service() {
    private val engine: GalleryDownloadEngine
        get() = GlobalContext.get().get()

    private val dispatchers: AppDispatchers
        get() = GlobalContext.getOrNull()?.getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()

    private val serviceScope by lazy { CoroutineScope(SupervisorJob() + dispatchers.io) }
    private var pumpJob: Job? = null
    private var progressJob: Job? = null
    private var lastStartId: Int = 0
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var isStopping: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isStopping = false
        enterForeground()
        withDownloadFallback("GalleryDownloadService", "Unable to acquire gallery download wake lock", Unit) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Raven:GalleryDownload")?.apply {
                setReferenceCounted(false)
                acquire(MAX_WAKE_LOCK_MS)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_PAUSE_ALL) {
            handlePauseAll(startId)
            return START_NOT_STICKY
        }
        isStopping = false
        enterForeground()
        if (pumpJob?.isActive != true) {
            startPump()
        }
        return START_NOT_STICKY
    }

    private fun handlePauseAll(startId: Int) {
        isStopping = true
        progressJob?.cancel()
        progressJob = null
        pumpJob?.cancel()
        pumpJob = null
        pauseInApplicationScope {
            allTasks().filter { it.status in ACTIVE_GALLERY_DOWNLOAD_STATUSES }.forEach { pause(it.id) }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        isStopping = true
        pauseInApplicationScope { pauseForTimeout() }
        serviceScope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun pauseInApplicationScope(action: suspend GalleryDownloadEngine.() -> Unit) {
        val downloadEngine = engine
        val applicationScope = GlobalContext.get().get<ApplicationScope>()
        applicationScope.launch(dispatchers.io) {
            try {
                downloadEngine.action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                RavenLog.w("GalleryDownloadService", "Unable to pause gallery downloads", failure)
            }
        }
    }

    override fun onDestroy() {
        isStopping = true
        serviceScope.cancel()
        wakeLock?.takeIf { it.isHeld }?.let { lock ->
            withDownloadFallback("GalleryDownloadService", "Unable to release gallery download wake lock", Unit, lock::release)
        }
        wakeLock = null
        super.onDestroy()
    }

    private fun enterForeground() {
        DownloadNotifications.ensureChannels(this)
        val initial = buildNotification(null, activeCount = 1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(FOREGROUND_NOTIFICATION_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(FOREGROUND_NOTIFICATION_ID, initial)
        }

        if (progressJob?.isActive != true) {
            progressJob = serviceScope.launch {
                var progressReadFailed = false
                engine.changes.collect {
                    val snapshot = try {
                        val all = engine.allTasks()
                        val primary = all.firstOrNull { it.status == DownloadStatus.DOWNLOADING }
                            ?: all.firstOrNull { it.errorCategory == DownloadErrorCategory.STORAGE }
                        primary to all.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        if (!progressReadFailed) RavenLog.w("GalleryDownloadService", "Unable to read download progress", failure)
                        null
                    }
                    progressReadFailed = snapshot == null
                    val notification = buildNotification(snapshot?.first, snapshot?.second ?: 0)
                    withContext(dispatchers.main) {
                        getSystemService(NotificationManager::class.java)
                            ?.notify(FOREGROUND_NOTIFICATION_ID, notification)
                    }
                    // StateFlow coalesces updates while this collector is rate limited.
                    delay(200L)
                }
            }
        }
    }

    private fun startPump() {
        pumpJob = serviceScope.launch {
            while (isActive && !isStopping) {
                val job = engine.launchNext(this) ?: break
                job.join()
            }
            withContext(dispatchers.main) {
                pumpJob = null
                if (!isStopping && engine.hasPendingRunnable() && engine.canRun) {
                    startPump()
                } else {
                    isStopping = true
                    progressJob?.cancel()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(lastStartId)
                }
            }
        }
    }

    private fun buildNotification(task: DownloadItem?, activeCount: Int): Notification {
        val privacySensitive = DownloadNotifications.isEffectiveNotificationPrivacySensitive(
            privacySensitive = engine.isNotificationPrivacySensitive(),
            launcherDisguised = DownloadNotifications.isLauncherDisguised(this),
        )
        val statusText = when {
            privacySensitive -> "正在处理离线下载"
            task == null -> "正在准备图集下载任务"
            else -> DownloadNotifications.formatGalleryProgressText(
                title = if (privacySensitive) "" else task.title,
                completedUnits = task.completedUnits,
                totalUnits = task.totalUnits,
                downloadedBytes = task.downloadedBytes,
                storageError = if (task.errorCategory == DownloadErrorCategory.STORAGE) {
                    task.errorMessage.orEmpty()
                } else {
                    null
                },
            )
        }
        val titleText = if (!privacySensitive && activeCount > 1) {
            "${getString(R.string.raven_gallery_download_channel)}（$activeCount 个任务）"
        } else {
            getString(R.string.raven_gallery_download_channel)
        }
        val pendingIntent = DownloadNotifications.buildOpenDownloadsPendingIntent(
            context = this,
            requestCode = FOREGROUND_NOTIFICATION_ID,
        )
        val hasStorageError = task?.errorCategory == DownloadErrorCategory.STORAGE
        val indeterminate = task == null || task.totalUnits <= 0 || hasStorageError
        val pauseIntent = if (DownloadNotifications.shouldAttachPauseAction(activeCount, hasStorageError)) {
            DownloadNotifications.buildPauseServicePendingIntent(
                context = this,
                serviceClass = GalleryDownloadService::class.java,
                action = ACTION_PAUSE_ALL,
                requestCode = PAUSE_ACTION_REQUEST_CODE,
            )
        } else {
            null
        }
        return DownloadNotifications.buildOngoingDownloadNotification(
            context = this,
            request = OngoingDownloadNotificationRequest(
                channelId = NOTIFICATION_CHANNEL_ID,
                title = titleText,
                contentText = statusText,
                contentIntent = pendingIntent,
                progress = if (privacySensitive || indeterminate) 0 else task?.completedUnits ?: 0,
                max = if (privacySensitive || indeterminate) 0 else task?.totalUnits ?: 0,
                indeterminate = privacySensitive || indeterminate,
                privacySensitive = privacySensitive,
                pausePendingIntent = pauseIntent,
                smallIconRes = R.drawable.ic_raven_notification_download,
            ),
        )
    }

    companion object {
        const val FOREGROUND_NOTIFICATION_ID: Int = 42
        const val NOTIFICATION_CHANNEL_ID: String = "raven-gallery-downloads"
        const val ACTION_PAUSE_ALL: String = DownloadNotifications.ACTION_PAUSE_ALL_GALLERY_DOWNLOADS
        private const val PAUSE_ACTION_REQUEST_CODE: Int =
            FOREGROUND_NOTIFICATION_ID + DownloadNotifications.PAUSE_ACTION_REQUEST_CODE_OFFSET
        private const val MAX_WAKE_LOCK_MS: Long = 6L * 60L * 60L * 1_000L
    }
}
