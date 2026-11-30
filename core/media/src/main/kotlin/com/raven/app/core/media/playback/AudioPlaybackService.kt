@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Intent
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.raven.app.core.media.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * 音声后台播放前台服务：认领 [AudioPlaybackController] 的 MediaSession，
 * 由 Media3 通知提供器负责播放通知与锁屏/蓝牙控制。
 * 划掉应用任务不打断正在播放的音声（与视频后台交接语义不同）。
 */
class AudioPlaybackService : MediaSessionService() {
    private val controller: AudioPlaybackController by inject()
    private val scope: CoroutineScope = MainScope()
    private var observeJob: Job? = null
    private var attachedSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIFICATION_ID)
                .setChannelId(AUDIO_NOTIFICATION_CHANNEL_ID)
                .setChannelName(R.string.raven_playback_channel)
                .build()
                .apply { setSmallIcon(R.drawable.ic_raven_notification_audio) },
        )
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() = controller.pause()
        })
        observeJob = scope.launch {
            controller.state.collect { snapshot ->
                if (snapshot == null) stopAudio()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START_AUDIO) {
            attach(controller.currentSession())
        }
        super.onStartCommand(intent, flags, startId)
        if (attachedSession == null && controller.currentSession() == null) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        attach(controller.currentSession())

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 音声语义：后台继续播放；仅当没有活动会话或已暂停且无人续播时才退出服务。
        val playing = controller.state.value?.isPlaying == true
        if (!playing) stopAudio()
    }

    override fun onDestroy() {
        observeJob?.cancel()
        observeJob = null
        detach()
        scope.cancel()
        clearListener()
        super.onDestroy()
    }

    private fun attach(session: MediaSession?): MediaSession? {
        if (session == null) return null
        if (attachedSession !== session) {
            detach()
            attachedSession = session
            addSession(session)
        }
        return session
    }

    private fun stopAudio() {
        detach()
        stopSelf()
    }

    private fun detach() {
        val current = attachedSession ?: return
        attachedSession = null
        // Media3 automatically removes a session from MediaSessionService when session.release()
        // runs on controller.stop(); guard with sessions.contains(...) to avoid IllegalArgumentException.
        if (sessions.contains(current)) {
            removeSession(current)
            onUpdateNotificationAsync(current, /* startInForeground = */ false)
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 44
        const val AUDIO_NOTIFICATION_CHANNEL_ID = "raven-audio"
        internal const val ACTION_START_AUDIO = "com.raven.app.action.START_AUDIO_PLAYBACK"
    }
}
