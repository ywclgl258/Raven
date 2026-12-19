package com.raven.app.core.media.download

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context

/**
 * Shared notification entry points for video and gallery downloads.
 *
 * Pure presentation helpers live in [DownloadProgressPresentation] and [DownloadEventNotifications];
 * this object owns only channel/action contracts, privacy policy, builders, and posting entry points.
 */
object DownloadNotifications {
    const val CHANNEL_VIDEO_PROGRESS: String = VideoDownloadService.NOTIFICATION_CHANNEL_ID
    const val CHANNEL_GALLERY_PROGRESS: String = GalleryDownloadService.NOTIFICATION_CHANNEL_ID
    const val CHANNEL_DOWNLOAD_EVENTS: String = "raven-download-events"

    const val BRAND_ACCENT_COLOR: Int = 0xFF317AF7.toInt() // HarmonyOS dark brand 宇宙蓝
    const val ERROR_ACCENT_COLOR: Int = 0xFFFF6B5E.toInt() // HarmonyOS AA error on dark surfaces
    const val PROGRESS_REMAINING_SEGMENT_COLOR: Int = 0xFF2E3033.toInt() // HarmonyOS background_fourth (dark)
    const val ANDROID_16_API_LEVEL: Int = 36

    const val ACTION_PAUSE_ALL_VIDEO_DOWNLOADS: String = "com.raven.app.action.PAUSE_ALL_VIDEO_DOWNLOADS"
    const val ACTION_PAUSE_ALL_GALLERY_DOWNLOADS: String = "com.raven.app.action.PAUSE_ALL_GALLERY_DOWNLOADS"
    const val LABEL_PAUSE_ACTION: String = "暂停"
    const val PAUSE_ACTION_REQUEST_CODE_OFFSET: Int = 1_000

    fun isEffectiveNotificationPrivacySensitive(privacySensitive: Boolean, launcherDisguised: Boolean): Boolean =
        privacySensitive || launcherDisguised

    fun isLauncherDisguised(context: Context?): Boolean = DownloadLauncherDisguise.isEnabled(context)

    fun resolveNotificationAccentColor(privacySensitive: Boolean, isError: Boolean = false): Int? = when {
        privacySensitive -> null
        isError -> ERROR_ACCENT_COLOR
        else -> BRAND_ACCENT_COLOR
    }

    fun shouldAttachPauseAction(activeCount: Int, hasBlockingError: Boolean = false): Boolean =
        activeCount > 0 && !hasBlockingError

    fun ensureChannels(context: Context) = DownloadNotificationBuilder.ensureChannels(context)

    fun buildOpenDownloadsPendingIntent(context: Context, requestCode: Int): PendingIntent? =
        DownloadNotificationBuilder.openDownloadsIntent(context, requestCode)

    fun buildPauseServicePendingIntent(
        context: Context,
        serviceClass: Class<out Service>,
        action: String,
        requestCode: Int,
    ): PendingIntent? = DownloadNotificationBuilder.pauseIntent(context, serviceClass, action, requestCode)

    fun buildOngoingDownloadNotification(context: Context, request: OngoingDownloadNotificationRequest): Notification =
        DownloadNotificationBuilder.ongoing(context, request)

    fun notifyDownloadCompleted(
        context: Context?,
        downloadId: String,
        title: String,
        isVideo: Boolean,
        detail: String? = null,
        privacySensitive: Boolean = false,
    ) = DownloadEventNotifications.post(context, downloadId, title, isVideo, detail, privacySensitive, isCompleted = true)

    fun notifyDownloadFailed(
        context: Context?,
        downloadId: String,
        title: String,
        isVideo: Boolean,
        errorDetail: String? = null,
        privacySensitive: Boolean = false,
    ) = DownloadEventNotifications.post(context, downloadId, title, isVideo, errorDetail, privacySensitive, isCompleted = false)
}
