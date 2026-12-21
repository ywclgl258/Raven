package com.raven.app.core.media.playback

import androidx.media3.common.Player
import com.raven.app.core.common.RustParsers
import kotlin.math.abs

internal enum class AudioHistoryAction { SKIP, UPDATE, COMPLETE }

internal data class AudioTick(
    val track: Int,
    val position: Long,
    val duration: Long,
    val buffering: Boolean,
    val ended: Boolean,
    val pollMs: Int,
    val history: AudioHistoryAction,
)

internal data class AudioPlaybackSample(
    val tracks: Int,
    val index: Int,
    val positionMs: Long,
    val durationMs: Long,
    val status: Int,
    val playWhenReady: Boolean,
    val playing: Boolean,
    val force: Boolean,
) {
    fun native(previous: AudioPlaybackState?): AudioTick? = RustParsers.request(717, {
        int(tracks)
        int(index)
        long(positionMs)
        long(durationMs)
        int(status)
        flag(playWhenReady)
        flag(playing)
        flag(force)
        flag(previous != null)
        previous?.let {
            int(it.currentTrackIndex)
            long(it.positionMs)
            long(it.durationMs)
        }
    }) {
        AudioTick(
            track = int().also { require(it in 0 until tracks) },
            position = long().also { require(it >= 0) },
            duration = long().also { require(it >= 0) },
            buffering = flag(),
            ended = flag(),
            pollMs = int().also { require(it == 0 || it == 500) },
            history = when (int()) {
                0 -> AudioHistoryAction.SKIP
                1 -> AudioHistoryAction.UPDATE
                2 -> AudioHistoryAction.COMPLETE
                else -> throw IllegalArgumentException("Invalid audio history action")
            },
        )
    }

    fun local(previous: AudioPlaybackState?): AudioTick {
        val track = index.coerceIn(0, tracks - 1)
        val position = positionMs.coerceAtLeast(0L)
        val duration = durationMs.coerceAtLeast(0L)
        val buffering = playWhenReady && status == Player.STATE_BUFFERING
        val throttle = previous != null && previous.currentTrackIndex == track && previous.durationMs == duration &&
            (previous.positionMs == position || playing && abs(previous.positionMs - position) < 3_000L)
        val history = when {
            track == 0 && position == 0L || !force && throttle -> AudioHistoryAction.SKIP
            track == tracks - 1 && duration > 0 && position >= (duration * 0.95).toLong() -> AudioHistoryAction.COMPLETE
            else -> AudioHistoryAction.UPDATE
        }
        return AudioTick(track, position, duration, buffering, status == Player.STATE_ENDED, if (playing || buffering) 500 else 0, history)
    }
}
