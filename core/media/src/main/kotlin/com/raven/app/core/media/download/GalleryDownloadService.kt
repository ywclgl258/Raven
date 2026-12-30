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
import com.raven.app.core.media.finishBlockedStart
import com.raven.app.core.database.isRuntimeReady
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent
import com.raven.app.core.media.R
import com.raven.app.core.media.driveMedia
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.network.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

/**
 * Dedicated `dataSync` foreground [Service] driving [GalleryDownloadEngine] with bounded
 * `PARTIAL_WAKE_LOCK`, throttled progress notification updates, and API 35 `onTimeout` graceful pause.
 */
class GalleryDownloadService : Service() {
    private val admitted by lazy { isRuntimeReady }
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
        if (admitted) dispatch(MediaEvent.GALLERY_CREATE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!admitted) {
            return finishBlockedStart(
                startId, FOREGROUND_NOTIFICATION_ID, NOTIFICATION_CHANNEL_ID,
                R.string.raven_gallery_download_channel, R.drawable.ic_raven_notification_download,
            )
        }
        lastStartId = startId
        if (intent?.action == ACTION_PAUSE_ALL) {
            dispatch(MediaEvent.GALLERY_PAUSE)
        } else {
            val observing = progressJob?.isActive == true
            val pumping = pumpJob?.isActive == true
            dispatch(MediaEvent.GALLERY_START, (if (observing) 1 else 0) or (if (pumping) 2 else 0))
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        if (admitted) dispatch(MediaEvent.GALLERY_TIMEOUT) else stopSelfResult(startId)
    }

    override fun onDestroy() {
        try {
            if (admitted) dispatch(MediaEvent.GALLERY_DESTROY)
        } finally {
            super.onDestroy()
        }
    }

    private fun dispatch(event: MediaEvent, state: Int = 0) {
        driveMedia(event, state) { effect ->
            when (effect) {
                MARK_RUNNING -> isStopping = false
                MARK_STOPPING -> isStopping = true
                START_FOREGROUND -> enterForeground()
                START_PROGRESS -> observeProgress()
                START_PUMP -> startPump()
                CLEAR_PUMP -> pumpJob = null
                CANCEL_PROGRESS -> progressJob.also { progressJob = null }?.cancel()
                CANCEL_PUMP -> pumpJob.also { pumpJob = null }?.cancel()
                PAUSE_ALL -> pauseInApplicationScope {
                    DownloadBatch.PAUSE_GALLERIES.select(allTasks()).forEach { pause(it.id) }
                }
                PAUSE_TIMEOUT -> pauseInApplicationScope { pauseForTimeout() }
                CANCEL_SCOPE -> serviceScope.cancel()
                ACQUIRE_WAKE -> acquireWakeLock()
                RELEASE_WAKE -> releaseWakeLock()
                STOP_FOREGROUND -> stopForeground(STOP_FOREGROUND_REMOVE)
                STOP_LATEST -> stopSelfResult(lastStartId)
                STOP_SERVICE -> stopSelf()
                else -> error("Unexpected gallery service operation $effect")
            }
        }
    }

    private fun acquireWakeLock() {
        withDownloadFallback("GalleryDownloadService", "Unable to acquire gallery download wake lock", Unit) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Raven:GalleryDownload")?.apply {
                setReferenceCounted(false)
                acquire(MAX_WAKE_LOCK_MS)
            }
        }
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

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.let { lock ->
            withDownloadFallback("GalleryDownloadService", "Unable to release gallery download wake lock", Unit, lock::release)
        }
        wakeLock = null
    }

    private fun enterForeground() {
        DownloadNotifications.ensureChannels(this)
        val initial = buildNotification(null, activeCount = 1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(FOREGROUND_NOTIFICATION_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(FOREGROUND_NOTIFICATION_ID, initial)
        }
    }

    private fun observeProgress() {
        progressJob = serviceScope.launch {
            var progressReadFailed = false
            engine.changes.collect {
                val snapshot = try {
                    val state = engine.queueSnapshot()
                    state.primary to state.runnableCount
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

    private fun startPump() {
        val pump = serviceScope.launch(start = CoroutineStart.LAZY) {
            val exhausted = try {
                while (isActive && !isStopping) {
                    val job = engine.launchNext(this) ?: break
                    job.join()
                }
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                RavenLog.w("GalleryDownloadService", "Gallery queue worker stopped", failure)
                false
            }
            withContext(dispatchers.main) {
                val pending = exhausted && withDownloadFallback(
                    "GalleryDownloadService", "Unable to check the gallery queue", false,
                ) { engine.hasPendingRunnable() }
                // A pause can cancel this pump and a subsequent start can install another
                // one while the queue read is suspended. Never drain the newer service.
                ensureActive()
                val state = (if (isStopping) 1 else 0) or
                    (if (pending) 2 else 0) or (if (engine.canRun) 4 else 0)
                dispatch(MediaEvent.GALLERY_DRAIN, state)
            }
        }
        pumpJob = pump
        pump.start()
    }

    private fun buildNotification(task: DownloadItem?, activeCount: Int): Notification {
        val notice = DownloadNotice.resolve(
            sensitive = engine.isNotificationPrivacySensitive(),
            disguised = DownloadNotifications.isLauncherDisguised(this),
            activeCount = activeCount,
            blocked = task?.errorCategory == DownloadErrorCategory.STORAGE,
            progress = task?.completedUnits ?: 0,
            max = task?.totalUnits ?: 0,
        )
        val privacySensitive = notice.redacted
        val statusText = when {
            privacySensitive -> "正在处理离线下载"
            task == null -> "正在准备图集下载任务"
            else -> DownloadProgressPresentation.galleryText(
                title = task.title,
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
        val titleText = if (notice.visibleCount > 0) {
            "${getString(R.string.raven_gallery_download_channel)}（${notice.visibleCount} 个任务）"
        } else {
            getString(R.string.raven_gallery_download_channel)
        }
        val pendingIntent = DownloadNotifications.buildOpenDownloadsPendingIntent(
            context = this,
            requestCode = FOREGROUND_NOTIFICATION_ID,
        )
        val pauseIntent = if (notice.allowPause) {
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
                progress = notice.progress,
                max = notice.max,
                indeterminate = notice.indeterminate,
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
