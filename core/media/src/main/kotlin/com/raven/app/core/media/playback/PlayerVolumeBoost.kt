package com.raven.app.core.media.playback

import android.media.audiofx.LoudnessEnhancer
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.raven.app.core.common.log.RavenLog

/**
 * Pure playback control helpers shared by [AudioPlaybackController] and [PlayerSessionController]
 * so seek clamping, replay from `STATE_ENDED`, and buffering pause decisions stay consistent and
 * JVM-testable without an Android Looper.
 */
internal fun clampSeekPositionMs(positionMs: Long, durationMs: Long?): Long =
    if (durationMs != null && durationMs > 0L) {
        positionMs.coerceIn(0L, durationMs)
    } else {
        positionMs.coerceAtLeast(0L)
    }

internal fun shouldPauseOnToggle(player: Player): Boolean =
    player.playWhenReady && player.playbackState != Player.STATE_ENDED

/**
 * Prepares [player] for starting playback:
 * - In `STATE_ENDED`, seeks back to the beginning (`seekTo(0, 0L)` for multi-track playlists or
 *   `seekTo(0L)` for single-item video playback) and returns `true` so callers can refresh track metadata.
 * - In `STATE_IDLE` with at least one media item, calls `prepare()`.
 */
internal fun prepareForPlay(player: Player, restartAtFirstTrack: Boolean): Boolean {
    return when {
        player.playbackState == Player.STATE_ENDED -> {
            if (restartAtFirstTrack) {
                player.seekTo(0, 0L)
            } else {
                player.seekTo(0L)
            }
            true
        }
        player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0 -> {
            player.prepare()
            false
        }
        else -> false
    }
}

/** Testable abstraction over Android's native [LoudnessEnhancer] audio effect. */
internal interface VolumeBoostEffect {
    fun setTargetGain(gainMillibels: Int)
    fun setEnabled(enabled: Boolean)
    fun release()
}

/**
 * Manages Android native [LoudnessEnhancer] (API 19+, zero third-party dependencies) bound to the
 * active ExoPlayer audio session.
 *
 * - `percent` is clamped to `100..200`.
 * - At `100`, any active enhancer is disabled and released immediately.
 * - Rebinds safely whenever `Player.Listener.onAudioSessionIdChanged` reports a new session ID.
 * - Strictly releases via `runCatching { effect.release() }` to prevent audio session leaks.
 */
@OptIn(UnstableApi::class)
internal class PlayerVolumeBoost(
    private val effectFactory: (audioSessionId: Int) -> VolumeBoostEffect? = ::createPlatformEnhancer,
) {
    var boostPercent: Int = MIN_PERCENT
        private set

    private var boundSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var effect: VolumeBoostEffect? = null

    fun setBoostPercent(percent: Int, currentAudioSessionId: Int): Int {
        val clamped = percent.coerceIn(MIN_PERCENT, MAX_PERCENT)
        boostPercent = clamped
        if (clamped <= MIN_PERCENT) {
            releaseEffect()
        } else {
            applyToSession(currentAudioSessionId)
        }
        return clamped
    }

    fun onAudioSessionIdChanged(audioSessionId: Int) {
        if (boostPercent <= MIN_PERCENT) {
            releaseEffect()
            return
        }
        applyToSession(audioSessionId)
    }

    fun release() {
        releaseEffect()
        boostPercent = MIN_PERCENT
    }

    private fun applyToSession(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId <= 0) {
            releaseEffect()
            return
        }
        val gainMb = gainMillibelsFor(boostPercent)
        val existing = effect
        if (existing != null && boundSessionId == audioSessionId) {
            val updated = runCatching {
                existing.setTargetGain(gainMb)
                existing.setEnabled(true)
            }
            if (updated.isSuccess) return
            RavenLog.w("Player", "LoudnessEnhancer update failed; recreating", updated.exceptionOrNull())
            releaseEffect()
        } else if (existing != null) {
            releaseEffect()
        }

        val created = runCatching { effectFactory(audioSessionId) }.getOrNull() ?: return
        val applied = runCatching {
            created.setTargetGain(gainMb)
            created.setEnabled(true)
        }
        if (applied.isSuccess) {
            effect = created
            boundSessionId = audioSessionId
        } else {
            RavenLog.w("Player", "LoudnessEnhancer apply failed on session=$audioSessionId", applied.exceptionOrNull())
            runCatching { created.release() }
        }
    }

    private fun releaseEffect() {
        val current = effect
        effect = null
        boundSessionId = C.AUDIO_SESSION_ID_UNSET
        if (current != null) {
            runCatching { current.setEnabled(false) }
            runCatching { current.release() }
        }
    }

    companion object {
        const val MIN_PERCENT: Int = 100
        const val MAX_PERCENT: Int = 200
        const val MAX_GAIN_MILLIBELS: Int = 1_500

        /** Maps `100..200%` linearly onto `0..1500 mB` (`0..15 dB`). */
        fun gainMillibelsFor(percent: Int): Int {
            val clamped = percent.coerceIn(MIN_PERCENT, MAX_PERCENT)
            return ((clamped - MIN_PERCENT) * MAX_GAIN_MILLIBELS) / (MAX_PERCENT - MIN_PERCENT)
        }

        private fun createPlatformEnhancer(audioSessionId: Int): VolumeBoostEffect? =
            runCatching {
                val native = LoudnessEnhancer(audioSessionId)
                object : VolumeBoostEffect {
                    override fun setTargetGain(gainMillibels: Int) {
                        native.setTargetGain(gainMillibels)
                    }

                    override fun setEnabled(enabled: Boolean) {
                        native.enabled = enabled
                    }

                    override fun release() {
                        native.release()
                    }
                }
            }.onFailure { error ->
                RavenLog.w("Player", "LoudnessEnhancer unavailable for session=$audioSessionId", error)
            }.getOrNull()
    }
}
