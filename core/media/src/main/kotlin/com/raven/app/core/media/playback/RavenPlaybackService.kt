@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.media.finishBlockedStart
import com.raven.app.core.database.isRuntimeReady
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent
import com.raven.app.core.media.R
import com.raven.app.core.media.driveMedia
import com.raven.app.core.media.download.DownloadNotifications
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/** Owns the system media session for a requested background playback handoff. */
class RavenPlaybackService : MediaSessionService() {
    private val admitted by lazy { isRuntimeReady }
    private val controller: PlayerSessionController by inject()
    private val settingsDataStore: SettingsDataStore by inject()
    private val scope = MainScope()
    private var settingsJob: Job? = null
    private var progressJob: Job? = null
    private var pauseCheckpoint: PlayerMessage? = null
    private var request: PlayerBackgroundPlayback.Request? = null
    private var session: MediaSession? = null

    private val playbackListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            pauseCheckpoint?.cancel()
            pauseCheckpoint = null
            request?.let { current ->
                val decision = PlaybackSignal.Pause(isCurrent(current), playWhenReady).resolve()
                if (decision.action == ServiceAction.CHECKPOINT) checkpointAfterPause(current)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = updateProgressCheckpointing()

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (PlaybackSignal.PlayerState(playbackState).resolve().action == ServiceAction.STOP) stopPlayback()
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!admitted) return
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIFICATION_ID)
                .setChannelId(PLAYBACK_CHANNEL_ID)
                .setChannelName(R.string.raven_playback_channel)
                .build()
                .apply { setSmallIcon(R.drawable.ic_raven_notification_video) },
        )
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() = stopPlayback()
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!admitted) {
            super.onStartCommand(null, flags, startId)
            return finishBlockedStart(
                startId, NOTIFICATION_ID, PLAYBACK_CHANNEL_ID,
                R.string.raven_playback_channel, R.drawable.ic_raven_notification_video,
            )
        }
        if (intent?.action == ACTION_START_PLAYBACK) {
            val pending = controller.backgroundPlayback.request
            val start = PlaybackSignal.VideoStart(
                pending != null, request === pending, pending?.engine?.playbackState ?: Player.STATE_IDLE,
            )
            when (start.resolve().action) {
                ServiceAction.STOP -> dispatch(MediaEvent.VIDEO_STOP, pending)
                ServiceAction.ATTACH -> dispatch(MediaEvent.VIDEO_ATTACH, checkNotNull(pending))
                else -> Unit
            }
        }
        super.onStartCommand(intent, flags, startId)
        if (session == null) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session?.takeIf { admitted && request === controller.backgroundPlayback.request }

    override fun onTaskRemoved(rootIntent: Intent?) = if (admitted) stopPlayback() else stopSelf()

    override fun onDestroy() {
        try {
            if (admitted) dispatch(MediaEvent.VIDEO_DESTROY) else scope.cancel()
        } finally {
            super.onDestroy()
        }
    }

    private fun stopPlayback() = dispatch(MediaEvent.VIDEO_STOP)

    private fun dispatch(event: MediaEvent, pending: PlayerBackgroundPlayback.Request? = null) {
        val previous = request
        driveMedia(event) { effect ->
            when (effect) {
                CANCEL_SETTINGS -> settingsJob.also { settingsJob = null }?.cancel()
                CANCEL_PROGRESS -> progressJob.also { progressJob = null }?.cancel()
                CANCEL_CHECKPOINT -> pauseCheckpoint.also { pauseCheckpoint = null }?.cancel()
                CLEAR_REVOKE -> request?.onRevoked = null
                REMOVE_LISTENER -> request?.engine?.removeListener(playbackListener)
                CHECKPOINT -> request?.checkpointProgress?.invoke(true)
                CLEAR_REQUEST -> request = null
                REMOVE_SESSION -> {
                    val current = session
                    session = null
                    if (current != null && sessions.contains(current)) {
                        removeSession(current)
                        onUpdateNotificationAsync(current, false)
                    }
                }
                ADD_SESSION -> {
                    val next = checkNotNull(pending).session
                    session = next
                    addSession(next)
                }
                ADD_LISTENER -> {
                    request = checkNotNull(pending)
                    pending.engine.addListener(playbackListener)
                }
                PUBLISH_REQUEST -> checkNotNull(pending).onRevoked = { dispatch(MediaEvent.VIDEO_REVOKE) }
                TRACK_PROGRESS -> updateProgressCheckpointing()
                OBSERVE_SETTINGS -> observeSettings(checkNotNull(pending))
                LOST_PREVIOUS -> previous?.let { controller.backgroundPlayback.serviceLost(it) }
                LOST_PENDING -> if (pending != null && pending !== previous) controller.backgroundPlayback.serviceLost(pending)
                CANCEL_SCOPE -> scope.cancel()
                CLEAR_LISTENER -> clearListener()
                STOP_SERVICE -> stopSelf()
                else -> error("Unexpected video playback operation $effect")
            }
        }
    }

    private fun observeSettings(pending: PlayerBackgroundPlayback.Request) {
        // A synchronous first emission can immediately revoke the handoff.
        settingsJob = scope.launch(start = CoroutineStart.LAZY) {
            settingsDataStore.settings.collect { settings ->
                val signal = PlaybackSignal.Settings(isCurrent(pending), settings.backgroundAudioPlayback)
                when (signal.resolve().action) {
                    ServiceAction.STOP -> stopPlayback()
                    ServiceAction.PRESENT -> pending.sessionPlayer.setPresentation(
                        pending.metadata,
                        privateMetadata = settingsDataStore.privacy.isIncognitoForSite(pending.siteId) ||
                            settings.shouldRedactPlaybackMetadata(
                                siteId = pending.siteId,
                                launcherDisguised = DownloadNotifications.isLauncherDisguised(this@RavenPlaybackService),
                            ),
                    )
                    else -> Unit
                }
            }
        }
        settingsJob?.start()
    }

    private fun isCurrent(candidate: PlayerBackgroundPlayback.Request): Boolean =
        request === candidate && controller.backgroundPlayback.request === candidate

    private fun checkpointAfterPause(paused: PlayerBackgroundPlayback.Request) {
        val engine = paused.engine
        // Media3 can publish playWhenReady=false before its playback thread stops the renderers
        // and updates the position. Return to the application looper after that command has run.
        pauseCheckpoint = engine.createMessage { _, _ ->
            pauseCheckpoint = null
            val decision = PlaybackSignal.Pause(isCurrent(paused), engine.playWhenReady).resolve()
            if (decision.action == ServiceAction.CHECKPOINT) paused.checkpointProgress(true)
        }.setLooper(engine.applicationLooper).send()
    }

    private fun updateProgressCheckpointing() {
        progressJob?.cancel()
        progressJob = null
        val current = request ?: return
        fun next() = PlaybackSignal.Progress(isCurrent(current), current.engine.isPlaying).resolve()
        val initial = next()
        if (initial.action != ServiceAction.POLL) return
        progressJob = scope.launch {
            var plan = initial
            while (isActive) {
                delay(plan.intervalMs)
                plan = next()
                if (plan.action != ServiceAction.POLL) break
                current.checkpointProgress(false)
            }
        }
    }

    companion object {
        private const val PLAYBACK_CHANNEL_ID = "raven-playback"
        private const val NOTIFICATION_ID = 43
        internal const val ACTION_START_PLAYBACK = "com.raven.app.action.START_BACKGROUND_PLAYBACK"
    }
}
