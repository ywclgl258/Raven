@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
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
        val snapshot = state.value
        RavenLog.w(
            "Player",
            "video track present but unselected for ${snapshot.siteId?.value}/${snapshot.mediaId} " +
                "stream=${snapshot.currentStream?.label}",
        )
        if (!fallback("当前清晰度无法在本机解码")) {
            player()?.pause()
            fail("当前设备无法解码该视频画面，请换一个清晰度或使用外部播放器", PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
        }
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        if (videoSize.width <= 0 || videoSize.height <= 0) return
        presentation.resetWatchdog()
        state.update {
            it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height, isVideoFrameReady = true)
        }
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

    override fun onPlayerError(error: PlaybackException) {
        if (generateSequence(error.cause) { it.cause }.any { it is MergingMediaSource.IllegalMergeException } &&
            fallbackFromSubtitleMerge()
        ) return
        RavenLog.e(
            "Player",
            "playback error code=${error.errorCodeName} (${error.errorCode}) " +
                "state=${state.value.siteId?.value}/${state.value.mediaId}",
            error,
        )
        if (isVideoDecoderError(error.errorCode) && fallback("当前清晰度解码失败")) return
        fail(errorMessage(error), error.errorCode)
    }

    private fun fail(message: String, code: Int) {
        stallTracker.onBufferingChanged(false, clockMs())
        state.update { it.copy(isPlaying = false, isBuffering = false, errorMessage = message, errorCode = code) }
    }

    private fun updateStallTracker() {
        val exo = player() ?: return
        stallTracker.onBufferingChanged(exo.playbackState == Player.STATE_BUFFERING && exo.playWhenReady, clockMs())
    }

    private fun errorMessage(error: PlaybackException): String = formatPlaybackErrorMessage(error)
}

internal fun isVideoDecoderError(errorCode: Int): Boolean =
    errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
        errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED

internal fun formatPlaybackHttpStatusMessage(responseCode: Int): String = when (responseCode) {
    429 -> "视频请求触发站点限流 (HTTP 429)，建议切换代理路线/节点或稍后重试"
    401 -> "视频需要登录验证，请登录后重试"
    403 -> "视频访问被拒绝或触发限流风控 (HTTP 403)，建议切换代理路线/节点或刷新后重试"
    404, 410 -> "视频地址已失效或不存在，请刷新后重试"
    else -> "视频加载失败（HTTP $responseCode），建议切换代理路线/节点或刷新后重试"
}

internal fun formatPlaybackErrorMessage(error: PlaybackException): String {
    val httpError = generateSequence<Throwable>(error.cause) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()
    if (httpError != null) {
        return formatPlaybackHttpStatusMessage(httpError.responseCode)
    }
    return when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_TIMEOUT -> "网络连接中断，请检查网络后重试"
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            "视频请求异常，可能触发限流或地址失效，建议切换代理路线/节点或刷新后重试"
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "视频地址已失效或不存在，请刷新后重试"
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "当前设备无法解码该清晰度，试试较低画质"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> "视频格式不支持，可换一个清晰度"
        else -> error.localizedMessage ?: "播放失败（${error.errorCodeName}）"
    }
}
