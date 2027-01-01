package com.raven.app.feature.reader.novel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder

internal enum class NovelTtsMediaAction {
    PLAY,
    PAUSE,
    TOGGLE,
    NEXT,
    PREVIOUS,
    STOP,
    NOISY,
}

/**
 * In-process bridge decoupling [NovelTtsMediaService] callbacks from the active
 * [NovelTtsController] instance.
 */
internal object NovelTtsMediaBridge {
    @Volatile
    private var listener: ((NovelTtsMediaAction) -> Unit)? = null

    fun bind(callback: (NovelTtsMediaAction) -> Unit) {
        listener = callback
    }

    fun unbind(callback: (NovelTtsMediaAction) -> Unit) {
        if (listener === callback) listener = null
    }

    fun dispatch(action: NovelTtsMediaAction) {
        listener?.invoke(action)
    }
}

/**
 * Foreground media service providing lock-screen / Bluetooth [MediaSession] controls
 * and automatic headphone-disconnect (`ACTION_AUDIO_BECOMING_NOISY`) pause for novel TTS.
 */
class NovelTtsMediaService : Service() {
    private var mediaSession: MediaSession? = null
    private var noisyRegistered = false
    private var currentTitle: String = DEFAULT_TITLE
    private var currentSubtitle: String = ""
    private var isPlaying: Boolean = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.NOISY)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val session = MediaSession(this, "RavenNovelTts").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.PLAY)
                override fun onPause() = NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.PAUSE)
                override fun onSkipToNext() = NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.NEXT)
                override fun onSkipToPrevious() = NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.PREVIOUS)
                override fun onStop() = NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.STOP)
            })
            isActive = true
        }
        mediaSession = session
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(noisyReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(noisyReceiver, filter)
        }
        noisyRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_UPDATE -> {
                currentTitle = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: DEFAULT_TITLE
                currentSubtitle = intent.getStringExtra(EXTRA_SUBTITLE).orEmpty()
                isPlaying = intent.getBooleanExtra(EXTRA_PLAYING, false)
                updateSessionAndNotification()
            }
            ACTION_PREV -> NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.PREVIOUS)
            ACTION_TOGGLE -> NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.TOGGLE)
            ACTION_NEXT -> NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.NEXT)
            ACTION_STOP -> {
                NovelTtsMediaBridge.dispatch(NovelTtsMediaAction.STOP)
                stopSelfSafely()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (noisyRegistered) {
            runCatching { unregisterReceiver(noisyReceiver) }
            noisyRegistered = false
        }
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(CHANNEL_ID, "轻小说听书", NotificationManager.IMPORTANCE_LOW).apply {
            description = "轻小说后台朗读与耳机控制"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun updateSessionAndNotification() {
        val session = mediaSession ?: return
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_STOP
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    if (isPlaying) 1f else 0f,
                )
                .build(),
        )
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, currentTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, currentSubtitle)
                .build(),
        )
        val notification = buildNotification(session)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun buildNotification(session: MediaSession): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val toggleLabel = if (isPlaying) "暂停" else "继续"
        return builder
            .setContentTitle(currentTitle)
            .setContentText(currentSubtitle.ifBlank { if (isPlaying) "正在朗读" else "已暂停" })
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setOngoing(isPlaying)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "上一句", actionIntent(ACTION_PREV, 1)).build())
            .addAction(Notification.Action.Builder(if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, toggleLabel, actionIntent(ACTION_TOGGLE, 2)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "下一句", actionIntent(ACTION_NEXT, 3)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "停止", actionIntent(ACTION_STOP, 4)).build())
            .build()
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, NovelTtsMediaService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(this, requestCode, intent, flags)
    }

    private fun stopSelfSafely() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val CHANNEL_ID = "raven_novel_tts"
        private const val NOTIFICATION_ID = 4109
        private const val DEFAULT_TITLE = "轻小说听书"
        private const val ACTION_UPDATE = "com.raven.app.novel_tts.UPDATE"
        private const val ACTION_PREV = "com.raven.app.novel_tts.PREV"
        private const val ACTION_TOGGLE = "com.raven.app.novel_tts.TOGGLE"
        private const val ACTION_NEXT = "com.raven.app.novel_tts.NEXT"
        private const val ACTION_STOP = "com.raven.app.novel_tts.STOP"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SUBTITLE = "subtitle"
        private const val EXTRA_PLAYING = "playing"

        fun update(context: Context, title: String, subtitle: String, isPlaying: Boolean) {
            runCatching {
                val intent = Intent(context, NovelTtsMediaService::class.java)
                    .setAction(ACTION_UPDATE)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_SUBTITLE, subtitle)
                    .putExtra(EXTRA_PLAYING, isPlaying)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, NovelTtsMediaService::class.java))
            }
        }
    }
}
