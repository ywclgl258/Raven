@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.BitmapLoader
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.MediaEffect
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent
import com.raven.app.core.media.R
import com.raven.app.core.media.driveMedia
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException

/** Main-thread handoff between the video host and the service. Both use the same ExoPlayer. */
internal class PlayerBackgroundPlayback(
    private val context: Context,
    private val onVideoTrackRestored: () -> Unit = {},
    private val onStartFailed: (String) -> Unit = {},
    private val bitmapLoaderProvider: () -> BitmapLoader? = ::resolveSharedMediaBitmapLoader,
) {
    private val serviceIntent = Intent(context, RavenPlaybackService::class.java)
        .setAction(RavenPlaybackService.ACTION_START_PLAYBACK)
    private var sessionPlayer: BackgroundSessionPlayer? = null
    private var mediaSession: MediaSession? = null

    var hostVisible = true
        private set

    var request: Request? = null
        private set

    fun attachPlayer(player: ExoPlayer) {
        val bridge = BackgroundSessionPlayer(player, context.getString(R.string.raven_private_media_title))
        bridge.setControlsEnabled(hostVisible)
        sessionPlayer = bridge
        val sessionBuilder = MediaSession.Builder(context, bridge)
            .setId("raven_player_${System.identityHashCode(this)}")
            .setMediaButtonPreferences(buildVideoMediaButtonSpecs().toCommandButtons(context))
        bitmapLoaderProvider()?.let { loader ->
            sessionBuilder.setBitmapLoader(CacheBitmapLoader(loader))
        }
        mediaSession = sessionBuilder.build()
    }

    fun setHostVisible(visible: Boolean) {
        hostVisible = visible
        if (visible) stop()
        sessionPlayer?.setControlsEnabled(visible || request != null)
    }

    fun start(
        player: ExoPlayer,
        siteId: SiteId?,
        offline: Boolean,
        sessionActivity: PendingIntent,
        title: String,
        artworkUrl: String,
        checkpointProgress: (force: Boolean) -> Unit,
    ): Boolean {
        val decision = PlaybackSignal.Handoff(
            player.playbackState, player.playWhenReady, player.currentMediaItem != null, request != null, offline,
        ).resolve()
        val wakeMode = when (decision.action) {
            ServiceAction.START_LOCAL -> C.WAKE_MODE_LOCAL
            ServiceAction.START_NETWORK -> C.WAKE_MODE_NETWORK
            ServiceAction.RETAIN -> return true
            else -> return false
        }
        val bridge = checkNotNull(sessionPlayer)
        val session = checkNotNull(mediaSession)
        val presentation = resolveMediaSessionPresentation(
            title = title,
            artist = null,
            artworkUrl = artworkUrl,
            privatePlaceholderTitle = context.getString(R.string.raven_private_media_title),
            redacted = false,
        )
        val detail = MediaMetadata.Builder()
            .setTitle(presentation.title)
            .setArtworkUri(presentation.artworkUriString?.let(::playbackArtworkUri))
            .build()
        val videoEnabled = C.TRACK_TYPE_VIDEO !in player.trackSelectionParameters.disabledTrackTypes
        val pending = Request(player, bridge, session, detail, siteId, videoEnabled, checkpointProgress)
        return try {
            driveMedia(MediaEvent.HANDOFF) { effect ->
                when (effect) {
                    SET_ACTIVITY -> session.setSessionActivity(sessionActivity)
                    ENABLE_CONTROLS -> bridge.setControlsEnabled(true)
                    DISABLE_VIDEO -> if (videoEnabled) setVideoTrackDisabled(player, disabled = true)
                    SET_WAKE -> player.setWakeMode(wakeMode)
                    START_SERVICE -> checkNotNull(ContextCompat.startForegroundService(context, serviceIntent))
                    PUBLISH_REQUEST -> request = pending
                    else -> restore(pending, effect)
                }
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IllegalStateException) {
            RavenLog.w("Player", "Could not start background playback", error)
            onStartFailed("后台音频播放启动受限，请检查通知或后台运行权限")
            false
        } catch (error: SecurityException) {
            RavenLog.w("Player", "Could not start background playback", error)
            onStartFailed("后台音频播放权限受限，请检查系统通知权限")
            false
        }
    }

    fun stop() {
        val active = request ?: return
        val revoke = active.onRevoked
        try {
            revoke?.invoke()
        } finally {
            clearRequest()
            if (revoke == null) context.stopService(serviceIntent)
        }
    }

    fun serviceLost(lost: Request) {
        if (request !== lost) return
        try {
            clearRequest()
        } finally {
            lost.engine.pause()
        }
    }

    fun release() {
        driveMedia(MediaEvent.RELEASE) { effect ->
            when (effect) {
                STOP_HANDOFF -> stop()
                RELEASE_SESSION -> mediaSession?.release()
                CLEAR_PLAYER -> {
                    mediaSession = null
                    sessionPlayer = null
                }
                else -> error("Unexpected player release operation $effect")
            }
        }
    }

    private fun clearRequest() {
        val active = request ?: return
        request = null
        driveMedia(MediaEvent.RESTORE) { restore(active, it) }
    }

    private fun restore(active: Request, effect: MediaEffect) {
        when (effect) {
            RESTORE_CONTROLS -> active.sessionPlayer.setControlsEnabled(hostVisible)
            CLEAR_METADATA -> active.sessionPlayer.setPresentation(MediaMetadata.EMPTY, privateMetadata = true)
            CLEAR_ACTIVITY -> active.session.setSessionActivity(null)
            RESTORE_VIDEO -> if (active.restoreVideo) setVideoTrackDisabled(active.engine, disabled = false)
            RESTORED -> if (active.restoreVideo) onVideoTrackRestored()
            CLEAR_WAKE -> active.engine.setWakeMode(C.WAKE_MODE_NONE)
            else -> error("Unexpected player restore operation $effect")
        }
    }

    private fun setVideoTrackDisabled(player: ExoPlayer, disabled: Boolean) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled)
            .build()
    }

    class Request(
        val engine: ExoPlayer,
        val sessionPlayer: BackgroundSessionPlayer,
        val session: MediaSession,
        val metadata: MediaMetadata,
        val siteId: SiteId?,
        val restoreVideo: Boolean,
        val checkpointProgress: (force: Boolean) -> Unit,
    ) {
        var onRevoked: (() -> Unit)? = null
    }
}

/** Presents only notification metadata and playback controls to system media controllers. */
internal class BackgroundSessionPlayer(player: Player, privateTitle: String) : ForwardingSimpleBasePlayer(player) {
    private val privateItem = MediaItem.Builder()
        .setMediaMetadata(MediaMetadata.Builder().setTitle(privateTitle).build())
        .build()
    private var displayItem = privateItem
    private var controlsEnabled = true
    private var lastTimeline: Timeline? = null
    private var sessionTimeline: Timeline = Timeline.EMPTY

    fun setControlsEnabled(enabled: Boolean) {
        if (controlsEnabled == enabled) return
        controlsEnabled = enabled
        invalidateState()
    }

    fun setPresentation(metadata: MediaMetadata, privateMetadata: Boolean) {
        val item = if (privateMetadata) privateItem else MediaItem.Builder().setMediaMetadata(metadata).build()
        if (displayItem == item) return
        displayItem = item
        lastTimeline = null
        invalidateState()
    }

    override fun getState(): State {
        val state = super.getState()
        if (lastTimeline !== state.timeline) {
            lastTimeline = state.timeline
            val item = displayItem
            sessionTimeline = object : ForwardingTimeline(state.timeline) {
                override fun getWindow(windowIndex: Int, window: Timeline.Window, defaultPositionProjectionUs: Long): Timeline.Window =
                    super.getWindow(windowIndex, window, defaultPositionProjectionUs).apply {
                        mediaItem = item
                        manifest = null
                    }
            }
        }
        return state.buildUpon()
            .setAvailableCommands(state.availableCommands.buildUpon()
                .removeAll(
                    Player.COMMAND_CHANGE_MEDIA_ITEMS,
                    Player.COMMAND_SET_MEDIA_ITEM,
                    Player.COMMAND_SET_PLAYLIST_METADATA,
                    Player.COMMAND_GET_TRACKS,
                    Player.COMMAND_GET_TEXT,
                )
                .removeIf(Player.COMMAND_PLAY_PAUSE, !controlsEnabled)
                .build())
            .setPlaylist(sessionTimeline, Tracks.EMPTY, displayItem.mediaMetadata)
            .setPlaylistMetadata(MediaMetadata.EMPTY)
            .setTimedMetadata(EMPTY_METADATA)
            .build()
    }

    private companion object {
        val EMPTY_METADATA = Metadata(C.TIME_UNSET)
    }
}
