@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import android.app.Notification
import android.content.Intent
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.PlatformScheduler
import androidx.media3.exoplayer.scheduler.Scheduler
import com.raven.app.core.media.R
import kotlin.math.roundToInt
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
    private val engine: VideoDownloadEngine
        get() = GlobalContext.get().get()

    override fun getDownloadManager(): DownloadManager = engine.manager

    override fun getScheduler(): Scheduler = PlatformScheduler(this, PLATFORM_SCHEDULER_JOB_ID)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE_ALL) {
            runCatching {
                engine.pauseAll()
                val hasActive = engine.manager.currentDownloads.any { dl ->
                    dl.state == Download.STATE_DOWNLOADING ||
                        dl.state == Download.STATE_QUEUED ||
                        dl.state == Download.STATE_RESTARTING
                }
                if (!hasActive) stopSelf(startId)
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
        val primary = downloads.firstOrNull { it.state == Download.STATE_DOWNLOADING }
            ?: downloads.firstOrNull()
        val activeCount = downloads.count {
            it.state == Download.STATE_DOWNLOADING ||
                it.state == Download.STATE_QUEUED ||
                it.state == Download.STATE_RESTARTING
        }
        val privacySensitive = DownloadNotifications.isEffectiveNotificationPrivacySensitive(
            privacySensitive = engine.isNotificationPrivacySensitive(),
            launcherDisguised = DownloadNotifications.isLauncherDisguised(this),
        )
        val title = if (privacySensitive) "" else primary?.let { engine.decodeMeta(it)?.title }.orEmpty()
        val waitingForNetwork = notMetRequirements != 0
        val fraction = primary?.let {
            DownloadNotifications.computeVideoProgressFraction(
                percentDownloaded = it.percentDownloaded,
                bytesDownloaded = it.bytesDownloaded,
                contentLength = it.contentLength,
                isCompleted = it.state == Download.STATE_COMPLETED,
            )
        } ?: 0f
        val statusText = if (privacySensitive) "正在处理离线下载" else primary?.let {
            DownloadNotifications.formatVideoProgressText(
                title = title,
                percentDownloaded = it.percentDownloaded,
                bytesDownloaded = it.bytesDownloaded,
                contentLength = it.contentLength,
                waitingForNetwork = waitingForNetwork,
            )
        } ?: "正在准备视频下载任务"
        val channelTitle = if (!privacySensitive && activeCount > 1) {
            "${getString(R.string.raven_video_download_channel)}（$activeCount 个任务）"
        } else {
            getString(R.string.raven_video_download_channel)
        }
        val contentIntent = DownloadNotifications.buildOpenDownloadsPendingIntent(
            context = this,
            requestCode = FOREGROUND_NOTIFICATION_ID,
        )
        val pauseIntent = if (DownloadNotifications.shouldAttachPauseAction(activeCount)) {
            DownloadNotifications.buildPauseServicePendingIntent(
                context = this,
                serviceClass = VideoDownloadService::class.java,
                action = ACTION_PAUSE_ALL,
                requestCode = PAUSE_ACTION_REQUEST_CODE,
            )
        } else {
            null
        }
        val determinate = !privacySensitive && !waitingForNetwork && fraction > 0f
        val progressPercent = (fraction * 100f).roundToInt().coerceIn(0, 100)
        return DownloadNotifications.buildOngoingDownloadNotification(
            context = this,
            request = OngoingDownloadNotificationRequest(
                channelId = NOTIFICATION_CHANNEL_ID,
                title = channelTitle,
                contentText = statusText,
                contentIntent = contentIntent,
                progress = if (determinate) progressPercent else 0,
                max = if (determinate) 100 else 0,
                indeterminate = !determinate,
                privacySensitive = privacySensitive,
                pausePendingIntent = pauseIntent,
                smallIconRes = R.drawable.ic_raven_notification_download,
            ),
        )
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        runCatching { engine.pauseAllForTimeout() }
        stopSelf()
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
