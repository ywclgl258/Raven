package com.raven.app.feature.player

import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.TimeBookmark
import kotlinx.coroutines.flow.update

internal class PlayerTransport(
    private val session: PlayerSessionState,
    private val playback: PlayerPlaybackPort,
    private val progressPolicy: PlayerProgressPolicy,
    private val queue: PlayerQueueController,
    private val library: PlayerLibraryCoordinator,
    private val onSeek: () -> Unit,
) {
    fun play() {
        if (playback.state.value.isEnded) queue.clearCountdown()
        playback.play()
    }

    fun pause() {
        playback.pause()
        session.activeTarget.value?.let(progressPolicy::persistAsync)
    }

    fun togglePlayPause() {
        if (playback.state.value.isEnded) queue.clearCountdown()
        val wasPlaying = playback.state.value.isPlaying
        playback.togglePlayPause()
        if (wasPlaying) session.activeTarget.value?.let(progressPolicy::persistAsync)
    }

    fun seekTo(positionMs: Long, exact: Boolean = false) {
        if (playback.state.value.isEnded) queue.clearCountdown()
        seek { if (exact) playback.seekPrecisely(positionMs) else playback.seekTo(positionMs) }
    }

    fun seekBy(deltaMs: Long) = seek { playback.seekBy(deltaMs) }

    private inline fun seek(move: () -> Unit) {
        session.activeTarget.value?.compositeKey?.let(progressPolicy::markUserSeeked)
        val hadActiveLoop = playback.state.value.loopRange.isActive
        move()
        if (hadActiveLoop && !playback.state.value.loopRange.isActive) {
            session.postNotice("已跳出循环区间，A-B 循环已自动清除")
        }
        onSeek()
    }

    fun seekByConfiguredStep(forward: Boolean) {
        val stepSeconds = session.effectivePlaybackPrefs.value.seekStepSeconds.coerceIn(1, 120)
        val deltaMs = stepSeconds * 1_000L * if (forward) 1L else -1L
        seekBy(deltaMs)
    }

    fun setLoopA(positionMs: Long) {
        val updated = playback.setLoopStart(positionMs)
        session.postNotice("已设 A 点 ${RavenFormatters.formatDurationMs(updated.startMs)}")
    }

    fun setLoopB(positionMs: Long): Boolean {
        return try {
            val updated = playback.setLoopEnd(positionMs)
            session.postNotice(
                "A-B 循环已开启 (${RavenFormatters.formatDurationMs(updated.startMs)} - " +
                    "${RavenFormatters.formatDurationMs(updated.endMs)})",
            )
            true
        } catch (error: IllegalArgumentException) {
            val msg = error.message ?: "B 点需要比 A 点至少晚 1 秒"
            session.postNotice(msg)
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage(msg))
            false
        }
    }

    fun clearLoop() {
        if (!playback.state.value.loopRange.hasStart) return
        playback.clearLoop()
        session.postNotice("已清除 A-B 循环")
    }

    fun jumpToLoopStart() {
        val startMs = playback.state.value.loopRange.startMs
        if (startMs >= 0L) playback.seekTo(startMs)
    }

    fun addTimeBookmark(label: String, groupName: String, positionMs: Long, endPositionMs: Long?) {
        val durationMs = progressPolicy.currentEffectiveDurationMs()
        if (endPositionMs != null) {
            val range = VideoLoopRange(positionMs, endPositionMs)
            if (!range.isActive || (durationMs > 0L && !range.isValidFor(durationMs))) {
                session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("无法保存：A-B 区间超出有效播放范围"))
                return
            }
        }
        library.addTimeBookmark(
            label = label,
            groupName = groupName,
            positionMs = positionMs,
            durationMs = durationMs,
            endPositionMs = endPositionMs,
        )
    }

    fun jumpToTimeBookmark(bookmark: TimeBookmark) {
        val endMs = bookmark.endPositionMs
        if (endMs == null) {
            seekTo(bookmark.positionMs)
            return
        }
        val engine = playback.state.value
        if (engine.siteId != bookmark.siteId || engine.mediaId != bookmark.mediaId) return
        queue.clearCountdown()
        val range = VideoLoopRange(bookmark.positionMs, endMs)
        if (playback.playLoop(range)) {
            session.postNotice("A-B 循环 · ${formatBookmarkPosition(range.startMs, range.endMs)}")
        } else {
            seekTo(bookmark.positionMs)
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage("此片段超出有效播放范围，已跳到起点"))
        }
    }

    fun clearNotice() {
        session.localState.update { it.copy(localNotice = null) }
        playback.clearNotice()
    }
}
