@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.media.R
import com.raven.app.core.media.download.DownloadNotifications
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/** Owns the system media session for a requested background playback handoff. */
class RavenPlaybackService : MediaSessionService() {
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
            if (!playWhenReady) request?.let(::checkpointAfterPause)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = updateProgressCheckpointing()

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) stopPlayback()
        }
    }

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIFICATION_ID)
                .setChannelId("raven-playback")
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
        if (intent?.action == ACTION_START_PLAYBACK) {
            val pending = controller.backgroundPlayback.request
            if (pending == null || pending.engine.playbackState == Player.STATE_ENDED ||
                pending.engine.playbackState == Player.STATE_IDLE
            ) {
                stopPlayback()
                pending?.let(controller.backgroundPlayback::serviceLost)
            } else if (request !== pending) {
                attach(pending)
            }
        }
        super.onStartCommand(intent, flags, startId)
        if (session == null) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session?.takeIf { request === controller.backgroundPlayback.request }

    override fun onTaskRemoved(rootIntent: Intent?) = stopPlayback()

    override fun onDestroy() {
        val previous = request
        detach()
        scope.cancel()
        clearListener()
        previous?.let(controller.backgroundPlayback::serviceLost)
        super.onDestroy()
    }

    private fun attach(pending: PlayerBackgroundPlayback.Request) {
        detach()
        request = pending
        pending.onRevoked = {
            detach()
            stopSelf()
        }
        val session = pending.session
        this.session = session
        pending.engine.addListener(playbackListener)
        addSession(session)
        updateProgressCheckpointing()
        settingsJob = scope.launch {
            settingsDataStore.settings.collect { settings ->
                if (controller.backgroundPlayback.request !== pending) return@collect
                if (!settings.backgroundAudioPlayback) {
                    stopPlayback()
                } else {
                    pending.sessionPlayer.setPresentation(
                        pending.metadata,
                        privateMetadata = settingsDataStore.privacy.isIncognitoForSite(pending.siteId) ||
                            settings.shouldRedactPlaybackMetadata(
                                siteId = pending.siteId,
                                launcherDisguised = DownloadNotifications.isLauncherDisguised(this@RavenPlaybackService),
                            ),
                    )
                }
            }
        }
    }

    private fun stopPlayback() {
        val previous = request
        detach()
        previous?.let(controller.backgroundPlayback::serviceLost)
        stopSelf()
    }

    private fun detach() {
        settingsJob?.cancel()
        settingsJob = null
        progressJob?.cancel()
        progressJob = null
        pauseCheckpoint?.cancel()
        pauseCheckpoint = null
        request?.let { current ->
            current.onRevoked = null
            current.engine.removeListener(playbackListener)
            current.checkpointProgress(true)
        }
        request = null
        val current = session
        session = null
        if (current != null && sessions.contains(current)) {
            removeSession(current)
            onUpdateNotificationAsync(current, /* startInForeground = */ false)
        }
    }

    private fun checkpointAfterPause(paused: PlayerBackgroundPlayback.Request) {
        val engine = paused.engine
        // Media3 can publish playWhenReady=false before its playback thread stops the renderers
        // and updates the position. Return to the application looper after that command has run.
        pauseCheckpoint = engine.createMessage { _, _ ->
            pauseCheckpoint = null
            if (request === paused && !engine.playWhenReady) paused.checkpointProgress(true)
        }.setLooper(engine.applicationLooper).send()
    }

    private fun updateProgressCheckpointing() {
        progressJob?.cancel()
        val current = request
        progressJob = if (current?.engine?.isPlaying == true) scope.launch {
            while (isActive) {
                delay(PROGRESS_CHECKPOINT_INTERVAL_MS)
                if (current.engine.isPlaying) current.checkpointProgress(false)
            }
        } else null
    }

    companion object {
        private const val PROGRESS_CHECKPOINT_INTERVAL_MS = 5_000L
        private const val NOTIFICATION_ID = 43
        internal const val ACTION_START_PLAYBACK = "com.raven.app.action.START_BACKGROUND_PLAYBACK"
    }
}
