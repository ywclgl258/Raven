@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.SeekParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Owns the A-B loop boundary on the playback thread and its current UI range. */
internal class PlayerLoopController(
    private val state: MutableStateFlow<PlayerEngineState>,
    private val player: () -> ExoPlayer?,
    private val syncSnapshot: () -> Unit,
) {
    private var loopBoundaryMessage: PlayerMessage? = null
    private var loopBoundaryGeneration = 0L

    fun setLoopStart(positionMs: Long): VideoLoopRange {
        val updated = state.value.loopRange.withStart(positionMs)
        updateLoop(updated)
        return updated
    }

    fun setLoopEnd(positionMs: Long): VideoLoopRange {
        val updated = state.value.loopRange.withEnd(positionMs)
        require(player()?.duration?.let { it <= 0L || updated.isValidFor(it) } != false) {
            "B 点超出视频时长"
        }
        updateLoop(updated)
        evaluateLoopTick()
        return updated
    }

    fun clearLoop() = updateLoop(VideoLoopRange.NONE)

    fun playLoop(range: VideoLoopRange): Boolean {
        val exo = player() ?: return false
        if (!exo.isCurrentMediaItemSeekable || !range.isActive || !isLoopValid(exo, range)) return false
        updateLoop(range)
        seekToLoopStart(exo, range)
        exo.play()
        syncSnapshot()
        return true
    }

    /** Refreshes progress and also handles B at the exact end of the media window. */
    fun evaluateLoopTick(): Boolean {
        val exo = player() ?: return false
        val repeated = repeatLoopIfDue(exo)
        syncSnapshot()
        return repeated
    }

    private fun updateLoop(range: VideoLoopRange) {
        state.update { it.copy(loopRange = range) }
        scheduleLoopBoundary()
    }

    fun scheduleLoopBoundary() {
        cancelLoopBoundary()
        val exo = player() ?: return
        val loop = state.value.loopRange
        if (!loop.isActive || exo.mediaItemCount == 0) return
        val generation = loopBoundaryGeneration
        loopBoundaryMessage = exo.createMessage { _, _ ->
            if (generation == loopBoundaryGeneration && repeatLoopIfDue(exo, atBoundary = true)) {
                syncSnapshot()
            }
        }.setLooper(exo.applicationLooper)
            .setPosition(loop.endMs)
            .send()
    }

    private fun repeatLoopIfDue(exo: ExoPlayer, atBoundary: Boolean = false): Boolean {
        val loop = state.value.loopRange
        if (!isLoopValid(exo, loop)) {
            clearLoop()
            return false
        }
        val ended = exo.playbackState == Player.STATE_ENDED && exo.playWhenReady
        val boundaryWhileBuffering = atBoundary && exo.playbackState == Player.STATE_BUFFERING &&
            exo.playWhenReady && exo.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
        if (!loop.isActive || !exo.isCurrentMediaItemSeekable || !(exo.isPlaying || ended || boundaryWhileBuffering)) return false
        if (!atBoundary && exo.currentPosition < loop.endMs && !ended) return false
        seekToLoopStart(exo, loop)
        return true
    }

    private fun isLoopValid(exo: ExoPlayer, loop: VideoLoopRange): Boolean =
        exo.duration <= 0L || loop.isValidFor(exo.duration)

    fun cancelLoopBoundary() {
        loopBoundaryGeneration++
        loopBoundaryMessage?.cancel()
        loopBoundaryMessage = null
    }

    private fun seekToLoopStart(exo: ExoPlayer, loop: VideoLoopRange) {
        // Invalidate any scheduled B callback before seeking (the foreground tick can win the race).
        cancelLoopBoundary()
        // Keep regular scrubbing fast while resolving B → A to the saved timestamp.
        val previous = exo.seekParameters
        exo.setSeekParameters(SeekParameters.EXACT)
        try {
            exo.seekTo(loop.startMs)
        } finally {
            exo.setSeekParameters(previous)
        }
        scheduleLoopBoundary()
    }
}
