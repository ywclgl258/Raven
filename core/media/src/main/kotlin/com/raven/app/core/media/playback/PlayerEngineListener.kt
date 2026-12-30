@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class PlayerEngineListener(
    private val state: MutableStateFlow<PlayerEngineState>,
    private val player: () -> ExoPlayer?,
    private val presentation: PlayerVideoPresentation,
    private val stallTracker: StallTracker,
    private val clockMs: () -> Long,
    private val syncSnapshot: (Boolean) -> Unit,
    private val fallback: (String) -> Boolean,
    private val repeatLoopAtEnd: () -> Boolean,
    private val fallbackFromSubtitleMerge: () -> Boolean,
    private val onAudioSessionChanged: (Int) -> Unit = {},
) : Player.Listener {
    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED && repeatLoopAtEnd()) return
        updateStallTracker()
        syncSnapshot(playbackState == Player.STATE_READY)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        updateStallTracker()
        syncSnapshot(false)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) = syncSnapshot(false)

    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
        // Media3 manages focus and noisy routes. Commit a transient loss as a pause so audio
        // cannot restart by itself when focus comes back.
        if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) {
            player()?.pause()
        }
    }

    override fun onTracksChanged(tracks: Tracks) {
        val exo = player()
        if (exo != null && state.value.externalSubtitleSelected) {
            PlayerTrackSelectorBridge.selectExternalSubtitle(exo, tracks)
        }
        val disabled = exo?.trackSelectionParameters?.disabledTrackTypes ?: emptySet()
        state.update { PlayerTrackSelectorBridge.updateOptions(it, tracks, C.TRACK_TYPE_TEXT in disabled) }
        if (!PlayerTrackSelectorBridge.hasUnsupportedUnselectedVideoTrack(tracks, C.TRACK_TYPE_VIDEO in disabled)) return
        recover(null)
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        if (videoSize.width <= 0 || videoSize.height <= 0) return
        state.update { it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height) }
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) =
        syncSnapshot(false)

    override fun onRenderedFirstFrame() {
        presentation.resetWatchdog()
        state.update { it.copy(isVideoFrameReady = true) }
    }

    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        state.update { it.copy(playbackSpeed = playbackParameters.speed) }
    }

    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        onAudioSessionChanged(audioSessionId)
    }

    override fun onPlayerError(error: PlaybackException) = recover(error)

    private fun recover(error: PlaybackException?) {
        val plan = state.value.failurePlan(error)
        for (step in plan.steps) {
            when (step) {
                PlaybackStep.REMOVE_SUBTITLE -> if (fallbackFromSubtitleMerge()) return
                PlaybackStep.LOG -> if (error == null) {
                    RavenLog.w("Player", "Video track present but unselected")
                } else {
                    RavenLog.e("Player", "Playback error code=${error.errorCodeName} (${error.errorCode})", error)
                }
                PlaybackStep.SAME_TIER -> {
                    val reason = if (error == null) "当前清晰度无法在本机解码" else "当前清晰度解码失败"
                    if (fallback(reason)) return
                }
                PlaybackStep.PAUSE -> player()?.pause()
            }
        }
        fail(plan.message(error), error?.errorCode ?: PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
    }

    private fun fail(message: String, code: Int) {
        stallTracker.onBufferingChanged(false, clockMs())
        state.update { it.copy(isPlaying = false, isBuffering = false, errorMessage = message, errorCode = code) }
    }

    private fun updateStallTracker() {
        val exo = player() ?: return
        stallTracker.onBufferingChanged(exo.playbackState == Player.STATE_BUFFERING && exo.playWhenReady, clockMs())
    }
}
