@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import android.app.Notification
import android.content.Intent
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.PlatformScheduler
import androidx.media3.exoplayer.scheduler.Scheduler
import com.raven.app.core.media.finishBlockedStart
import com.raven.app.core.database.isRuntimeReady
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent
import com.raven.app.core.media.R
import com.raven.app.core.media.driveMedia
import org.koin.core.context.GlobalContext

/**
 * Media3 `dataSync` foreground [DownloadService] for video downloads with API 35 `onTimeout` graceful pause.
 */
class VideoDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    NOTIFICATION_CHANNEL_ID,
    R.string.raven_video_download_channel,
    0,
) {
    private val admitted by lazy { isRuntimeReady }
    private val engine: VideoDownloadEngine
        get() = GlobalContext.get().get()

    // Media3 1.11.1 creates and resumes the manager in onCreate, then requires
    // that exact helper in onDestroy. Only run this pair for an admitted instance.
    override fun onCreate() {
        if (admitted) super.onCreate()
    }

    override fun onDestroy() {
        if (admitted) super.onDestroy()
    }

    override fun getDownloadManager(): DownloadManager = engine.manager

    override fun getScheduler(): Scheduler = PlatformScheduler(this, PLATFORM_SCHEDULER_JOB_ID)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!admitted) {
            return finishBlockedStart(
                startId, FOREGROUND_NOTIFICATION_ID, NOTIFICATION_CHANNEL_ID,
                R.string.raven_video_download_channel, R.drawable.ic_raven_notification_download,
            )
        }
        if (intent?.action == ACTION_PAUSE_ALL) {
            withDownloadFallback("VideoDownloadService", "Unable to pause video downloads from notification", Unit) {
                engine.pauseAll()
                val hasActive = engine.manager.currentDownloads.any(Download::keepsProgressPolling)
                driveMedia(MediaEvent.VIDEO_PAUSED, if (hasActive) 1 else 0) { effect ->
                    check(effect == STOP_LATEST)
                    stopSelf(startId)
                }
            }
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int,
    ): Notification {
        DownloadNotifications.ensureChannels(this)
        val transfers = downloads.map(Download::captureTransfer)
        val plan = transfers.takeIf { it.isNotEmpty() }?.transferPlan()
        val waitingForNetwork = notMetRequirements != 0
        val notice = DownloadNotice.resolve(
            sensitive = engine.isNotificationPrivacySensitive(),
            disguised = DownloadNotifications.isLauncherDisguised(this),
            activeCount = plan?.activeCount ?: 0,
            indeterminate = waitingForNetwork || plan == null || plan.fraction <= 0f,
            progress = plan?.barPercent ?: 0,
            max = 100,
        )
        val privacySensitive = notice.redacted
        val statusText = when {
            privacySensitive -> "正在处理离线下载"
            plan == null -> "正在准备视频下载任务"
            else -> {
                val primary = transfers[plan.primary]
                DownloadProgressPresentation.videoText(
                    title = engine.decodeMeta(downloads[plan.primary])?.title.orEmpty(),
                    percentDownloaded = primary.percent,
                    bytesDownloaded = plan.downloadedBytes,
                    contentLength = primary.length,
                    waitingForNetwork = waitingForNetwork,
                    computedPercent = plan.displayPercent,
                )
            }
        }
        val channelTitle = if (notice.visibleCount > 0) {
            "${getString(R.string.raven_video_download_channel)}（${notice.visibleCount} 个任务）"
        } else {
            getString(R.string.raven_video_download_channel)
        }
        val contentIntent = DownloadNotifications.buildOpenDownloadsPendingIntent(
            context = this,
            requestCode = FOREGROUND_NOTIFICATION_ID,
        )
        val pauseIntent = if (notice.allowPause) {
            DownloadNotifications.buildPauseServicePendingIntent(
                context = this,
                serviceClass = VideoDownloadService::class.java,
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
                title = channelTitle,
                contentText = statusText,
                contentIntent = contentIntent,
                progress = notice.progress,
                max = notice.max,
                indeterminate = notice.indeterminate,
                privacySensitive = privacySensitive,
                pausePendingIntent = pauseIntent,
                smallIconRes = R.drawable.ic_raven_notification_download,
            ),
        )
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        if (!admitted) {
            stopSelfResult(startId)
            return
        }
        driveMedia(MediaEvent.VIDEO_TIMEOUT) { effect ->
            when (effect) {
                PAUSE_TIMEOUT -> withDownloadFallback("VideoDownloadService", "Unable to pause timed-out video downloads", Unit) {
                    engine.pauseAllForTimeout()
                }
                STOP_SERVICE -> stopSelf()
                else -> error("Unexpected video service operation $effect")
            }
        }
    }

    companion object {
        const val FOREGROUND_NOTIFICATION_ID: Int = 40
        const val PLATFORM_SCHEDULER_JOB_ID: Int = 41
        const val NOTIFICATION_CHANNEL_ID: String = "raven-video-downloads"
        const val EXTRA_OPEN_DOWNLOADS: String = "raven_open_downloads"
        const val ACTION_PAUSE_ALL: String = DownloadNotifications.ACTION_PAUSE_ALL_VIDEO_DOWNLOADS
        private const val PAUSE_ACTION_REQUEST_CODE: Int =
            FOREGROUND_NOTIFICATION_ID + DownloadNotifications.PAUSE_ACTION_REQUEST_CODE_OFFSET
    }
}
