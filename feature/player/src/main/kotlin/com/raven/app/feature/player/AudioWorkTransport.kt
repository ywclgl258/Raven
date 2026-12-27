package com.raven.app.feature.player

import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioWorkPlayback
import com.raven.app.core.media.playback.isLocalAudioFile
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.VideoDetail
import kotlinx.coroutines.flow.update
import kotlin.math.abs
import kotlin.random.Random

fun AudioWorkViewModel.advanceQueue(open: (MediaItem, String) -> Unit) {
    val store = queueStore ?: return
    val previous = store.sessionFor(route.queueToken, siteId, route.mediaId) ?: return
    val shuffled = playbackPort.shuffleMode.value
    val nextIndex = if (shuffled) {
        shuffledQueueIndex(previous.items.size, previous.currentIndex, previous.token.hashCode()) ?: return
    } else {
        previous.currentIndex + 1
    }
    val next = previous.items.getOrNull(nextIndex) ?: return
    if (previous.offlineOnly || (privateLibrary != null && privateLibrary.snapshot()?.allowsMedia(next.siteId, next.id) != true)) {
        _messages.tryEmit("当前无法打开下一项")
        return
    }
    val advanced = if (shuffled) {
        store.select(previous.token, siteId, route.mediaId, nextIndex)
    } else {
        store.advance(previous.token, siteId, route.mediaId)
    } ?: return
    try {
        open(next, advanced.token)
    } catch (_: Exception) {
        store.restore(previous, advanced)
        _messages.tryEmit("无法打开队列下一项")
        return
    }
    if (uiState.value.isLoadedWorkActive) playbackPort.stop()
}

/** Deterministically picks a random unplayed candidate so a failed hand-off retries the same item. */
internal fun shuffledQueueIndex(itemCount: Int, currentIndex: Int, seed: Int): Int? {
    if (itemCount <= 1 || currentIndex !in 0 until itemCount) return null
    return (0 until itemCount).filter { it != currentIndex }.shuffled(Random(seed)).firstOrNull()
}

/** 主播放/暂停入口：已激活则切换播放/暂停（出错时重试）；未激活则优先从上次听音进度续播。 */
fun AudioWorkViewModel.playPrimaryAction() {
    val state = uiState.value
    if (state.isLoadedWorkActive) {
        if (state.playback?.errorMessage != null) {
            retryPlayback()
        } else {
            playbackPort.togglePlayPause()
        }
        return
    }
    val resume = state.savedResume
    startPlayback(
        detail = state.detail,
        startTrackIndex = resume?.trackIndex ?: defaultStartTrackIndex(state),
        startPositionMs = resume?.positionMs ?: 0L,
    )
}

/** 忽略历史进度，从默认（基础音频）目录第一轨开头重新开始播放。 */
fun AudioWorkViewModel.restartFromBeginning() {
    startPlayback(
        detail = uiState.value.detail,
        startTrackIndex = defaultStartTrackIndex(uiState.value),
        startPositionMs = 0L,
    )
}

/** 首次起播定位：默认内容目录（如「本編」）的第一轨，避免从 SE/特典轨误起播。 */
internal fun defaultStartTrackIndex(state: AudioWorkUiState): Int {
    val tracks = state.tracks
    if (tracks.isEmpty()) return 0
    val defaultFolder = resolveDefaultAudioFolder(state.trackFolders) ?: return 0
    return tracks.firstOrNull { it.folder == defaultFolder }?.index ?: 0
}

/** 播放失败时清除错误并重新拉起当前音轨。 */
fun AudioWorkViewModel.retryPlayback() {
    val state = uiState.value
    playbackPort.clearError()
    val detail = state.detail
    if (detail == null) {
        reload()
        return
    }
    val playback = state.playback
    if (state.isLoadedWorkActive && playback != null) {
        startPlayback(
            detail = detail,
            startTrackIndex = playback.currentTrackIndex,
            startPositionMs = playback.positionMs,
        )
    } else {
        playPrimaryAction()
    }
}

/** 开始/接管播放：整部作品全部音轨装入播放列表，播完按当前循环模式衔接。 */
fun AudioWorkViewModel.startPlayback(
    detail: VideoDetail? = uiState.value.detail,
    startTrackIndex: Int = 0,
    startPositionMs: Long = 0L,
) {
    val d = detail ?: return
    val streams = uiState.value.playbackStreams.ifEmpty { d.streams }
    if (streams.isEmpty()) return
    val speed = contentState.value.preferredSpeed
    playbackPort.play(
        AudioWorkPlayback(
            siteId = d.item.siteId,
            mediaId = d.item.id,
            workUrl = d.item.url.ifBlank { route.url },
            title = d.item.title,
            coverUrl = d.item.coverUrl,
            streams = streams,
            trackLabels = streams.map { it.label },
            startTrackIndex = startTrackIndex.coerceIn(0, streams.lastIndex),
            startPositionMs = startPositionMs.coerceAtLeast(0L),
            queueToken = queueStore?.sessionFor(route.queueToken, siteId, route.mediaId)?.token,
        ),
    )
    if (abs(speed - 1.0f) >= 0.01f) {
        playbackPort.setSpeed(speed)
    }
}

/** 点选播放列表中的任意音轨：未起播则直接从该轨起播，已在播则切轨并继续播放。 */
fun AudioWorkViewModel.selectTrack(index: Int) {
    val state = uiState.value
    val trackCount = state.tracks.size
    if (trackCount <= 0) return
    val target = index.coerceIn(0, trackCount - 1)
    val switchToDownload = state.playback?.isOffline == false && state.playbackStreams.getOrNull(target)?.isLocalAudioFile == true
    if (!state.isLoadedWorkActive || switchToDownload) {
        startPlayback(state.detail, startTrackIndex = target, startPositionMs = 0L)
        return
    }
    playbackPort.seekToTrack(target)
    if (state.playback?.isPlaying != true) {
        playbackPort.resume()
    }
}

fun AudioWorkViewModel.skipToPreviousTrack() {
    val state = uiState.value
    val trackCount = state.tracks.size
    if (trackCount <= 1 || !state.isLoadedWorkActive) return
    if (state.shuffleMode) {
        playbackPort.seekToPreviousTrack()
        return
    }
    val currentIndex = state.activeTrackIndex.coerceIn(0, trackCount - 1)
    val target = when {
        currentIndex > 0 -> currentIndex - 1
        state.repeatMode == AudioRepeatMode.REPEAT_ALL -> trackCount - 1
        else -> return
    }
    selectTrack(target)
}

fun AudioWorkViewModel.skipToNextTrack() {
    val state = uiState.value
    val trackCount = state.tracks.size
    if (trackCount <= 1) return
    if (!state.isLoadedWorkActive) {
        playPrimaryAction()
        return
    }
    if (state.shuffleMode) {
        playbackPort.seekToNextTrack()
        return
    }
    val currentIndex = state.activeTrackIndex.coerceIn(0, trackCount - 1)
    val target = when {
        currentIndex < trackCount - 1 -> currentIndex + 1
        state.repeatMode == AudioRepeatMode.REPEAT_ALL -> 0
        else -> return
    }
    selectTrack(target)
}

fun AudioWorkViewModel.togglePlayPause() = playbackPort.togglePlayPause()

fun AudioWorkViewModel.seekTo(positionMs: Long) = playbackPort.seekTo(positionMs)

fun AudioWorkViewModel.seekBy(deltaMs: Long) = playbackPort.seekBy(deltaMs)

fun AudioWorkViewModel.seekToTrack(index: Int) = playbackPort.seekToTrack(index)

fun AudioWorkViewModel.setSpeed(speed: Float) {
    val clamped = speed.coerceIn(AudioPlaybackController.MIN_SPEED, AudioPlaybackController.MAX_SPEED)
    contentState.update { it.copy(preferredSpeed = clamped) }
    playbackPort.setSpeed(clamped)
}

fun AudioWorkViewModel.setSeekStepSeconds(seconds: Int) {
    val clamped = seconds.coerceIn(
        AppSettings.MIN_AUDIO_SEEK_STEP_SECONDS,
        AppSettings.MAX_AUDIO_SEEK_STEP_SECONDS,
    )
    playbackPort.setSeekStepSeconds(clamped)
    _messages.tryEmit("快进 / 快退步长：${clamped} 秒")
}

fun AudioWorkViewModel.toggleShuffle() {
    val enabled = !uiState.value.shuffleMode
    playbackPort.setShuffleMode(enabled)
    _messages.tryEmit(if (enabled) "随机播放：开启" else "随机播放：关闭（恢复原序）")
}

fun AudioWorkViewModel.cycleRepeatMode() {
    val next = playbackPort.repeatMode.value.next()
    setRepeatMode(next)
}

fun AudioWorkViewModel.setRepeatMode(mode: AudioRepeatMode) {
    playbackPort.setRepeatMode(mode)
    _messages.tryEmit("播放模式：${mode.label}")
}

fun AudioWorkViewModel.setSleepTimerMinutes(minutes: Int) {
    if (playbackPort.setSleepTimerMinutes(minutes)) {
        _messages.tryEmit("已设置 ${minutes} 分钟后暂停播放")
    } else {
        _messages.tryEmit(
            "睡眠定时支持 ${AudioPlaybackController.MIN_SLEEP_MINUTES} 至 ${AudioPlaybackController.MAX_SLEEP_MINUTES} 分钟",
        )
    }
}

fun AudioWorkViewModel.setSleepAfterCurrentTrack() {
    playbackPort.setSleepAfterCurrentTrack()
    _messages.tryEmit("将在本轨播完后自动暂停")
}

fun AudioWorkViewModel.cancelSleepTimer() {
    if (!playbackPort.sleepTimer.value.isActive) return
    playbackPort.cancelSleepTimer()
    _messages.tryEmit("已取消睡眠定时")
}

fun AudioWorkViewModel.clearPlaybackError() = playbackPort.clearError()

/** 关闭播放并清掉迷你栏/通知。 */
fun AudioWorkViewModel.stopPlayback() {
    playbackPort.stop()
    _messages.tryEmit("已停止音声播放")
}
