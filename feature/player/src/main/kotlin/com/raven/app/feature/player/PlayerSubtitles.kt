package com.raven.app.feature.player

import android.net.Uri
import com.raven.app.core.media.playback.ExternalSubtitleLoadResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal class PlayerSubtitles(
    private val session: PlayerSessionState,
    private val playback: PlayerPlaybackPort,
) {
    private var subtitleJob: Job? = null
    private val offsetMs = MutableStateFlow(0)
    val subtitleOffsetMs = offsetMs.asStateFlow()

    fun selectAudioTrack(groupIndex: Int, trackIndex: Int) {
        playback.selectAudioTrack(groupIndex, trackIndex)
        session.postNotice("已切换音轨")
    }

    fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int) {
        playback.selectSubtitleTrack(groupIndex, trackIndex)
        session.postNotice("已开启字幕")
    }

    fun disableSubtitles() {
        playback.disableSubtitles()
        session.postNotice("已关闭字幕")
    }

    fun setSubtitleOffsetSeconds(seconds: Float) {
        val steps = (seconds * 20f).roundToInt().coerceIn(-200, 200)
        offsetMs.value = steps * 50
    }

    fun adjustSubtitleOffsetMs(deltaMs: Int) {
        offsetMs.value = (offsetMs.value + deltaMs).coerceIn(-10_000, 10_000)
    }

    fun loadPickedSubtitle(targetKey: String, uri: Uri) {
        val target = session.activeTarget.value?.takeIf { it.compositeKey == targetKey } ?: return
        loadExternalSubtitle(target, uri)
    }

    fun removeExternalSubtitle() {
        val target = session.activeTarget.value ?: return
        cancel()
        subtitleJob = session.scope.launch {
            playback.removeExternalSubtitle(target.siteId, target.mediaId, forget = !session.latestAppSettings.value.incognitoMode)
            resetOffset()
        }
    }

    fun loadExternalSubtitle(target: PlayerLaunchArgs, uri: Uri?) {
        cancel()
        subtitleJob = session.scope.launch {
            val result = playback.loadExternalSubtitle(
                target.siteId,
                target.mediaId,
                uri,
                remember = !session.latestAppSettings.value.incognitoMode,
            )
            if (session.activeTarget.value?.compositeKey != target.compositeKey) return@launch
            val message = when (result) {
                ExternalSubtitleLoadResult.LOADED -> if (uri == null) null else "已加载本地字幕"
                ExternalSubtitleLoadResult.SESSION_ONLY -> "已加载本地字幕，文件授权仅在本次播放有效"
                ExternalSubtitleLoadResult.UNSUPPORTED -> "无法读取字幕内容，请选择有效的 SRT、VTT、ASS 或 SSA 文件"
                ExternalSubtitleLoadResult.UNAVAILABLE -> "字幕文件无法访问，请重新选择"
                ExternalSubtitleLoadResult.IGNORE -> null
            }
            if (message != null) session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage(message))
        }
    }

    fun resetOffset() {
        offsetMs.value = 0
    }

    fun cancel() {
        subtitleJob?.cancel()
    }
}
