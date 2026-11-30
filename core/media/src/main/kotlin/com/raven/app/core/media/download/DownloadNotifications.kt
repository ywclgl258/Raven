package com.raven.app.core.media.download

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.media.R
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Pure-Kotlin representation of an Android 16 [Notification.ProgressStyle.Segment].
 * Every segment produced by [DownloadNotifications.buildProgressSegments] has [length] > 0.
 */
data class ProgressSegmentSpec(
    val length: Int,
    val color: Int,
)

/**
 * Pure-Kotlin decision model for rendering an ongoing download notification across API 24–36.
 */
data class DownloadProgressNotificationSpec(
    val useProgressStyle: Boolean,
    val progress: Int,
    val max: Int,
    val indeterminate: Boolean,
    val accentColor: Int?,
    val segments: List<ProgressSegmentSpec>,
    val showPauseAction: Boolean,
)

/**
 * Pure-Kotlin presentation spec for download completion/failure event notifications.
 */
data class DownloadEventNotificationContent(
    val title: String,
    val body: String,
    val accentColor: Int?,
    val visibilitySecret: Boolean,
)

/**
 * Parameter bundle for [DownloadNotifications.buildOngoingDownloadNotification].
 */
data class OngoingDownloadNotificationRequest(
    val channelId: String,
    val title: String,
    val contentText: String,
    val contentIntent: PendingIntent?,
    val progress: Int,
    val max: Int,
    val indeterminate: Boolean,
    val privacySensitive: Boolean,
    val pausePendingIntent: PendingIntent? = null,
    val pauseActionLabel: String = DownloadNotifications.LABEL_PAUSE_ACTION,
    @DrawableRes val smallIconRes: Int = R.drawable.ic_raven_notification_download,
)

/**
 * Shared notification channel management, pure progress-formatting helpers, Android 16
 * [Notification.ProgressStyle] builder, and completion/failure notification emitters for both
 * video ([VideoDownloadService]) and gallery ([GalleryDownloadService]) offline downloads.
 */
object DownloadNotifications {
    const val CHANNEL_VIDEO_PROGRESS: String = VideoDownloadService.NOTIFICATION_CHANNEL_ID
    const val CHANNEL_GALLERY_PROGRESS: String = GalleryDownloadService.NOTIFICATION_CHANNEL_ID
    const val CHANNEL_DOWNLOAD_EVENTS: String = "raven-download-events"

    /** Raven Crimson brand accent for native Android notifications (never used in Compose). */
    const val BRAND_ACCENT_COLOR: Int = 0xFFFF4D58.toInt()

    /** Error accent for failed download event notifications in non-private mode. */
    const val ERROR_ACCENT_COLOR: Int = 0xFFEF4444.toInt()

    /** Muted dark-zinc track color for the remaining portion of Android 16 ProgressStyle bars. */
    const val PROGRESS_REMAINING_SEGMENT_COLOR: Int = 0xFF3F3F46.toInt()

    /** Matches [Build.VERSION_CODES.BAKLAVA] (Android 16) for pure-JVM testability. */
    const val ANDROID_16_API_LEVEL: Int = 36

    const val ACTION_PAUSE_ALL_VIDEO_DOWNLOADS: String = "com.raven.app.action.PAUSE_ALL_VIDEO_DOWNLOADS"
    const val ACTION_PAUSE_ALL_GALLERY_DOWNLOADS: String = "com.raven.app.action.PAUSE_ALL_GALLERY_DOWNLOADS"
    const val LABEL_PAUSE_ACTION: String = "暂停"
    const val PAUSE_ACTION_REQUEST_CODE_OFFSET: Int = 1_000
    private const val LAUNCHER_DEFAULT_CLASS_NAME: String = "com.raven.app.LauncherDefault"

    /**
     * Combines explicit lock/incognito/private-library posture with desktop launcher disguise
     * so notifications never leak brand Crimson or media titles when disguised.
     */
    fun isEffectiveNotificationPrivacySensitive(
        privacySensitive: Boolean,
        launcherDisguised: Boolean,
    ): Boolean = privacySensitive || launcherDisguised

    /**
     * Checks whether the default Raven launcher alias is disabled (i.e. app icon is disguised as
     * Notes / Calculator / Reader). Falls back safely to `false` on any PackageManager error.
     */
    fun isLauncherDisguised(context: Context?): Boolean {
        val appContext = context?.applicationContext ?: return false
        return runCatching {
            val defaultLauncher = ComponentName(appContext.packageName, LAUNCHER_DEFAULT_CLASS_NAME)
            appContext.packageManager.getComponentEnabledSetting(defaultLauncher) ==
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }.getOrDefault(false)
    }

    /**
     * Resolves the native notification tint color. Returns `null` in privacy-sensitive/disguised
     * posture so the system applies a neutral monochrome tint instead of leaking brand Crimson.
     */
    fun resolveNotificationAccentColor(
        privacySensitive: Boolean,
        isError: Boolean = false,
    ): Int? = when {
        privacySensitive -> null
        isError -> ERROR_ACCENT_COLOR
        else -> BRAND_ACCENT_COLOR
    }

    /**
     * Partitions a determinate progress range `[0, max]` into valid positive-length segments for
     * Android 16 [Notification.ProgressStyle].
     */
    fun buildProgressSegments(
        progress: Int,
        max: Int,
        completedColor: Int = BRAND_ACCENT_COLOR,
        remainingColor: Int = PROGRESS_REMAINING_SEGMENT_COLOR,
    ): List<ProgressSegmentSpec> {
        if (max <= 0) return emptyList()
        val clamped = progress.coerceIn(0, max)
        val remaining = max - clamped
        return buildList(2) {
            if (clamped > 0) add(ProgressSegmentSpec(length = clamped, color = completedColor))
            if (remaining > 0) add(ProgressSegmentSpec(length = remaining, color = remainingColor))
        }
    }

    /**
     * Computes whether Android 16 [Notification.ProgressStyle] should be activated and normalizes
     * progress values, segment layout, accent color, and pause-action visibility.
     */
    fun resolveProgressNotificationSpec(
        sdkInt: Int,
        progress: Int,
        max: Int,
        indeterminate: Boolean,
        privacySensitive: Boolean,
        allowPauseAction: Boolean = true,
    ): DownloadProgressNotificationSpec {
        val effectiveIndeterminate = privacySensitive || indeterminate || max <= 0
        val normalizedMax = if (effectiveIndeterminate) 0 else max.coerceAtLeast(1)
        val normalizedProgress = if (effectiveIndeterminate) 0 else progress.coerceIn(0, normalizedMax)
        val useProgressStyle = sdkInt >= ANDROID_16_API_LEVEL && !privacySensitive && !effectiveIndeterminate
        val accentColor = resolveNotificationAccentColor(privacySensitive = privacySensitive, isError = false)
        val segments = if (useProgressStyle) {
            buildProgressSegments(progress = normalizedProgress, max = normalizedMax)
        } else {
            emptyList()
        }
        return DownloadProgressNotificationSpec(
            useProgressStyle = useProgressStyle,
            progress = normalizedProgress,
            max = normalizedMax,
            indeterminate = effectiveIndeterminate,
            accentColor = accentColor,
            segments = segments,
            showPauseAction = allowPauseAction,
        )
    }

    fun shouldAttachPauseAction(
        activeCount: Int,
        hasBlockingError: Boolean = false,
    ): Boolean = activeCount > 0 && !hasBlockingError

    fun formatEventNotificationContent(
        isCompleted: Boolean,
        isVideo: Boolean,
        title: String,
        detail: String?,
        privacySensitive: Boolean,
    ): DownloadEventNotificationContent {
        if (privacySensitive) {
            return DownloadEventNotificationContent(
                title = if (isCompleted) "离线下载已完成" else "离线下载失败",
                body = if (isCompleted) "内容已保存到离线下载" else "下载失败，请打开应用查看详情",
                accentColor = null,
                visibilitySecret = true,
            )
        }
        val kindLabel = when {
            isCompleted && isVideo -> "视频离线下载完成"
            isCompleted -> "图集离线下载完成"
            isVideo -> "视频离线下载失败"
            else -> "图集离线下载失败"
        }
        val cleanTitle = title.ifBlank { if (isVideo) "离线视频" else "离线图集" }
        val body = if (!detail.isNullOrBlank()) "$cleanTitle · $detail" else cleanTitle
        return DownloadEventNotificationContent(
            title = kindLabel,
            body = body,
            accentColor = resolveNotificationAccentColor(privacySensitive = false, isError = !isCompleted),
            visibilitySecret = false,
        )
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1_024L -> "$safe B"
            safe < 1_024L * 1_024L -> String.format(Locale.ROOT, "%.1f KB", safe / 1_024.0)
            safe < 1_024L * 1_024L * 1_024L -> String.format(Locale.ROOT, "%.1f MB", safe / (1_024.0 * 1_024.0))
            else -> String.format(Locale.ROOT, "%.2f GB", safe / (1_024.0 * 1_024.0 * 1_024.0))
        }
    }

    fun computeVideoProgressFraction(
        percentDownloaded: Float,
        bytesDownloaded: Long,
        contentLength: Long,
        isCompleted: Boolean,
        fallback: Float = 0f,
    ): Float {
        if (isCompleted) return 1f
        if (percentDownloaded >= 0f && percentDownloaded.isFinite()) {
            return (percentDownloaded / 100f).coerceIn(0f, 1f)
        }
        if (contentLength > 0L && bytesDownloaded > 0L) {
            return (bytesDownloaded.toFloat() / contentLength.toFloat()).coerceIn(0f, 0.99f)
        }
        return fallback.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    }

    fun formatVideoProgressText(
        title: String,
        percentDownloaded: Float,
        bytesDownloaded: Long,
        contentLength: Long,
        waitingForNetwork: Boolean,
    ): String {
        val cleanTitle = title.ifBlank { "视频任务" }
        if (waitingForNetwork) {
            return "等待网络条件 · $cleanTitle"
        }
        val safeBytes = bytesDownloaded.coerceAtLeast(0L)
        val hasKnownPercent = percentDownloaded >= 0f && percentDownloaded.isFinite()
        val computedPercent = when {
            hasKnownPercent -> percentDownloaded.roundToInt().coerceIn(0, 100)
            contentLength > 0L && safeBytes > 0L ->
                ((safeBytes.toDouble() / contentLength.toDouble()) * 100.0).roundToInt().coerceIn(0, 99)
            else -> -1
        }
        return when {
            computedPercent >= 0 && contentLength > 0L ->
                "$cleanTitle · $computedPercent% · ${formatBytes(safeBytes)} / ${formatBytes(contentLength)}"
            computedPercent >= 0 ->
                "$cleanTitle · $computedPercent% · 已下载 ${formatBytes(safeBytes)}"
            safeBytes > 0L ->
                "$cleanTitle · 已下载 ${formatBytes(safeBytes)}"
            else ->
                "$cleanTitle · 正在连接…"
        }
    }

    fun formatGalleryProgressText(
        title: String,
        completedUnits: Int,
        totalUnits: Int,
        downloadedBytes: Long,
        storageError: String?,
    ): String {
        if (!storageError.isNullOrBlank()) {
            return "存储写入失败：$storageError"
        }
        val cleanTitle = title.ifBlank { "图集任务" }
        val safeTotal = totalUnits.coerceAtLeast(0)
        val safeDone = completedUnits.coerceIn(0, safeTotal.coerceAtLeast(completedUnits.coerceAtLeast(0)))
        val pct = if (safeTotal > 0) ((safeDone.toFloat() / safeTotal.toFloat()) * 100f).roundToInt().coerceIn(0, 100) else 0
        val base = if (safeTotal > 0) {
            "$cleanTitle · $safeDone / $safeTotal 页 ($pct%)"
        } else {
            "$cleanTitle · 正在准备页面"
        }
        return if (downloadedBytes > 0L) {
            "$base · ${formatBytes(downloadedBytes)}"
        } else {
            base
        }
    }

    fun stableEventNotificationId(downloadId: String): Int {
        val positiveHash = downloadId.hashCode() and 0x7FFF_FFFF
        return 10_000 + (positiveHash % 100_000)
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val channels = listOf(
            NotificationChannel(
                CHANNEL_VIDEO_PROGRESS,
                context.getString(R.string.raven_video_download_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
            },
            NotificationChannel(
                CHANNEL_GALLERY_PROGRESS,
                context.getString(R.string.raven_gallery_download_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
            },
            NotificationChannel(
                CHANNEL_DOWNLOAD_EVENTS,
                context.getString(R.string.raven_download_events_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        channels.forEach(nm::createNotificationChannel)
    }

    fun buildOpenDownloadsPendingIntent(
        context: Context,
        requestCode: Int,
    ): PendingIntent? {
        val launchIntent = Intent(Intent.ACTION_MAIN)
            .setClassName(context.packageName, "com.raven.app.MainActivity")
            .putExtra(VideoDownloadService.EXTRA_OPEN_DOWNLOADS, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            requestCode,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun buildPauseServicePendingIntent(
        context: Context,
        serviceClass: Class<out Service>,
        action: String,
        requestCode: Int,
    ): PendingIntent? {
        if (action.isBlank()) return null
        val pauseIntent = Intent(context, serviceClass).setAction(action)
        return PendingIntent.getService(
            context,
            requestCode,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Builds a foreground download notification that upgrades to Android 16 (API 36)
     * [Notification.ProgressStyle] for non-private determinate progress, and falls back to
     * [NotificationCompat.Builder.setProgress] on API < 36, indeterminate progress, or privacy mode.
     */
    fun buildOngoingDownloadNotification(
        context: Context,
        request: OngoingDownloadNotificationRequest,
    ): Notification {
        val effectivePrivacySensitive = isEffectiveNotificationPrivacySensitive(
            privacySensitive = request.privacySensitive,
            launcherDisguised = isLauncherDisguised(context),
        )
        val spec = resolveProgressNotificationSpec(
            sdkInt = Build.VERSION.SDK_INT,
            progress = request.progress,
            max = request.max,
            indeterminate = request.indeterminate,
            privacySensitive = effectivePrivacySensitive,
            allowPauseAction = request.pausePendingIntent != null,
        )
        if (spec.useProgressStyle && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            return buildApi36ProgressNotification(
                context = context,
                request = request,
                spec = spec,
                effectivePrivacySensitive = effectivePrivacySensitive,
            )
        }
        val builder = NotificationCompat.Builder(context, request.channelId)
            .setSmallIcon(request.smallIconRes)
            .setContentTitle(request.title)
            .setContentText(request.contentText)
            .setContentIntent(request.contentIntent)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(spec.max, spec.progress, spec.indeterminate)
        spec.accentColor?.let(builder::setColor)
        if (effectivePrivacySensitive) {
            builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
        }
        if (spec.showPauseAction && request.pausePendingIntent != null) {
            builder.addAction(
                android.R.drawable.ic_media_pause,
                request.pauseActionLabel,
                request.pausePendingIntent,
            )
        }
        return builder.build()
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun buildApi36ProgressNotification(
        context: Context,
        request: OngoingDownloadNotificationRequest,
        spec: DownloadProgressNotificationSpec,
        effectivePrivacySensitive: Boolean,
    ): Notification {
        val progressStyle = Notification.ProgressStyle()
            .setStyledByProgress(true)
            .setProgressIndeterminate(false)
            .setProgress(spec.progress)
            .setProgressSegments(
                spec.segments.map { segment ->
                    Notification.ProgressStyle.Segment(segment.length)
                        .setColor(segment.color)
                },
            )
        val builder = Notification.Builder(context, request.channelId)
            .setSmallIcon(request.smallIconRes)
            .setContentTitle(request.title)
            .setContentText(request.contentText)
            .setContentIntent(request.contentIntent)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setStyle(progressStyle)
        spec.accentColor?.let(builder::setColor)
        if (effectivePrivacySensitive) {
            builder.setVisibility(Notification.VISIBILITY_SECRET)
        }
        if (spec.showPauseAction && request.pausePendingIntent != null) {
            val pauseAction = Notification.Action.Builder(
                Icon.createWithResource(context, android.R.drawable.ic_media_pause),
                request.pauseActionLabel,
                request.pausePendingIntent,
            ).build()
            builder.addAction(pauseAction)
        }
        return builder.build()
    }

    @SuppressLint("MissingPermission")
    fun notifyDownloadCompleted(
        context: Context?,
        downloadId: String,
        title: String,
        isVideo: Boolean,
        detail: String? = null,
        privacySensitive: Boolean = false,
    ) {
        val appContext = context?.applicationContext ?: return
        if (!canPostNotifications(appContext)) return
        ensureChannels(appContext)
        val notificationId = stableEventNotificationId(downloadId)
        val effectivePrivacySensitive = isEffectiveNotificationPrivacySensitive(
            privacySensitive = privacySensitive,
            launcherDisguised = isLauncherDisguised(appContext),
        )
        val content = formatEventNotificationContent(
            isCompleted = true,
            isVideo = isVideo,
            title = title,
            detail = detail,
            privacySensitive = effectivePrivacySensitive,
        )
        val builder = NotificationCompat.Builder(appContext, CHANNEL_DOWNLOAD_EVENTS)
            .setSmallIcon(R.drawable.ic_raven_notification_download_done)
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setContentIntent(buildOpenDownloadsPendingIntent(appContext, notificationId))
            .setAutoCancel(true)
        content.accentColor?.let(builder::setColor)
        if (content.visibilitySecret) builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
        runCatching {
            NotificationManagerCompat.from(appContext).notify(notificationId, builder.build())
        }
    }

    @SuppressLint("MissingPermission")
    fun notifyDownloadFailed(
        context: Context?,
        downloadId: String,
        title: String,
        isVideo: Boolean,
        errorDetail: String? = null,
        privacySensitive: Boolean = false,
    ) {
        val appContext = context?.applicationContext ?: return
        if (!canPostNotifications(appContext)) return
        ensureChannels(appContext)
        val notificationId = stableEventNotificationId(downloadId)
        val effectivePrivacySensitive = isEffectiveNotificationPrivacySensitive(
            privacySensitive = privacySensitive,
            launcherDisguised = isLauncherDisguised(appContext),
        )
        val content = formatEventNotificationContent(
            isCompleted = false,
            isVideo = isVideo,
            title = title,
            detail = errorDetail,
            privacySensitive = effectivePrivacySensitive,
        )
        val builder = NotificationCompat.Builder(appContext, CHANNEL_DOWNLOAD_EVENTS)
            .setSmallIcon(R.drawable.ic_raven_notification_error)
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setContentIntent(buildOpenDownloadsPendingIntent(appContext, notificationId))
            .setAutoCancel(true)
        content.accentColor?.let(builder::setColor)
        if (content.visibilitySecret) builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
        runCatching {
            NotificationManagerCompat.from(appContext).notify(notificationId, builder.build())
        }
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
}

/**
 * Caches the persisted lock/privacy posture so event notifications can avoid exposing media
 * titles on the lock screen without suspending on DataStore inside notification emitters.
 */
class DownloadNotificationPrivacy(
    settingsDataStore: SettingsDataStore,
    scope: CoroutineScope,
    private val privateLibrary: PrivateLibraryAccess? = null,
) {
    private val sensitive = MutableStateFlow(true)

    init {
        scope.launch {
            settingsDataStore.settings.collect { settings ->
                sensitive.value = settings.appLockEnabled || settings.privacyScreenSecure || settings.incognitoMode
            }
        }
    }

    fun isSensitive(): Boolean {
        if (sensitive.value) return true
        val policy = privateLibrary?.snapshot(includeUnlocked = false)
        return privateLibrary != null && (policy == null || policy.restoring || policy.hasPrivateData)
    }
}
