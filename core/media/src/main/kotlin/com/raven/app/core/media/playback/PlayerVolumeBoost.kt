package com.raven.app.core.media.playback

import android.media.audiofx.LoudnessEnhancer
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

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
 * - Disables and releases the effect, even when the platform rejects the disable call.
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
            val updated = tryMediaOperation("Player", "Could not update volume boost") {
                existing.setTargetGain(gainMb)
                existing.setEnabled(true)
            }
            if (updated != null) return
        }
        releaseEffect()

        val created = tryMediaOperation("Player", "Could not create volume boost") { effectFactory(audioSessionId) }
            ?: return
        try {
            val applied = tryMediaOperation("Player", "Could not apply volume boost") {
                created.setTargetGain(gainMb)
                created.setEnabled(true)
            }
            if (applied != null) {
                effect = created
                boundSessionId = audioSessionId
            }
        } finally {
            if (effect !== created) tryMediaOperation("Player", "Could not release unused volume boost", created::release)
        }
    }

    private fun releaseEffect() {
        val current = effect
        effect = null
        boundSessionId = C.AUDIO_SESSION_ID_UNSET
        if (current == null) return
        try {
            tryMediaOperation("Player", "Could not disable volume boost") { current.setEnabled(false) }
        } finally {
            tryMediaOperation("Player", "Could not release volume boost", current::release)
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

        private fun createPlatformEnhancer(audioSessionId: Int): VolumeBoostEffect {
            val native = LoudnessEnhancer(audioSessionId)
            return object : VolumeBoostEffect {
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
        }
    }
}
