@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Intent
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.raven.app.core.media.finishBlockedStart
import com.raven.app.core.database.isRuntimeReady
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent
import com.raven.app.core.media.R
import com.raven.app.core.media.driveMedia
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
    private val admitted by lazy { isRuntimeReady }
    private val controller: AudioPlaybackController by inject()
    private val scope: CoroutineScope = MainScope()
    private var observeJob: Job? = null
    private var attachedSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        if (!admitted) return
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
        if (!admitted) {
            // Advance LifecycleService without dispatching a stale media command.
            super.onStartCommand(null, flags, startId)
            return finishBlockedStart(
                startId, NOTIFICATION_ID, AUDIO_NOTIFICATION_CHANNEL_ID,
                R.string.raven_playback_channel, R.drawable.ic_raven_notification_audio,
            )
        }
        if (intent?.action == ACTION_START_AUDIO) {
            attach(controller.currentSession())
        }
        super.onStartCommand(intent, flags, startId)
        if (attachedSession == null && controller.currentSession() == null) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        if (admitted) attach(controller.currentSession()) else null

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!admitted) return stopSelf()
        // 音声语义：后台继续播放；仅当没有活动会话或已暂停且无人续播时才退出服务。
        val playing = controller.state.value?.isPlaying == true
        if (PlaybackSignal.AudioRemoved(playing).resolve().action == ServiceAction.STOP) stopAudio()
    }

    override fun onDestroy() {
        try {
            if (admitted) dispatch(MediaEvent.AUDIO_DESTROY) else scope.cancel()
        } finally {
            super.onDestroy()
        }
    }

    private fun attach(session: MediaSession?): MediaSession? {
        val plan = PlaybackSignal.AudioAttach(session != null, attachedSession === session).resolve()
        return when (plan.action) {
            ServiceAction.ATTACH -> {
                dispatch(MediaEvent.AUDIO_ATTACH, checkNotNull(session))
                attachedSession
            }
            ServiceAction.RETAIN -> session
            else -> null
        }
    }

    private fun stopAudio() = dispatch(MediaEvent.AUDIO_STOP)

    private fun dispatch(event: MediaEvent, next: MediaSession? = null) {
        driveMedia(event) { effect ->
            when (effect) {
                CANCEL_OBSERVER -> observeJob.also { observeJob = null }?.cancel()
                ADD_SESSION -> {
                    attachedSession = checkNotNull(next)
                    addSession(next)
                }
                REMOVE_SESSION -> {
                    // Media3 drops sessions released by the controller before this callback.
                    val current = attachedSession
                    attachedSession = null
                    if (current != null && sessions.contains(current)) {
                        removeSession(current)
                        onUpdateNotificationAsync(current, false)
                    }
                }
                CANCEL_SCOPE -> scope.cancel()
                CLEAR_LISTENER -> clearListener()
                STOP_SERVICE -> stopSelf()
                else -> error("Unexpected audio playback operation $effect")
            }
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 44
        const val AUDIO_NOTIFICATION_CHANNEL_ID = "raven-audio"
        internal const val ACTION_START_AUDIO = "com.raven.app.action.START_AUDIO_PLAYBACK"
    }
}
