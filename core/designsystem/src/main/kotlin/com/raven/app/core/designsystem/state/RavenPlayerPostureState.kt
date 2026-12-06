package com.raven.app.core.designsystem.state

import androidx.compose.runtime.Immutable
import kotlin.math.abs

/** Minimum horizontal drag distance in `dp` before a player scrubber gesture commits to seeking. */
const val RAVEN_SCRUBBER_HORIZONTAL_THRESHOLD_DP: Float = 4f

/** Five canonical player presentation postures in Raven Design System v3.1. */
enum class RavenPlayerPosture {
    PORTRAIT,
    LANDSCAPE,
    FULLSCREEN,
    PIP,
    TABLETOP,
}

/**
 * Ten playback parameters preserved intact across every [RavenPlayerPosture] transition
 * (including entering/exiting PiP and foldable tabletop posture changes).
 */
@Immutable
data class RavenPlayerPreservedState(
    val positionMs: Long,
    val isPlaying: Boolean,
    val playbackSpeed: Float = 1f,
    val qualityId: String? = null,
    val subtitleId: String? = null,
    val volume: Float = 1f,
    val brightness: Float = -1f,
    val queueIndex: Int = 0,
    val chapterIndex: Int = 0,
    val sleepTimerRemainingMs: Long = 0L,
)

/** Outcome of resolving a requested [RavenPlayerPosture] transition. */
@Immutable
data class RavenPlayerPostureTransition(
    val posture: RavenPlayerPosture,
    val returnPosture: RavenPlayerPosture,
    val dismissSheets: Boolean,
    val hideControls: Boolean,
)

/**
 * Resolves a player posture transition while enforcing all three forbidden transitions:
 * 1. `PIP -> TABLETOP` is rejected while still in `PIP`; exit PiP first before entering tabletop.
 * 2. `TABLETOP` ignores `PORTRAIT` / `LANDSCAPE` screen rotations until tabletop posture ends.
 * 3. `FULLSCREEN -> PIP` never records `FULLSCREEN` as [RavenPlayerPostureTransition.returnPosture]
 *    and exiting `PIP` never restores directly back into `FULLSCREEN`.
 */
fun resolvePlayerPostureTransition(
    current: RavenPlayerPosture,
    requested: RavenPlayerPosture,
    returnPosture: RavenPlayerPosture = RavenPlayerPosture.PORTRAIT,
    supportsPip: Boolean = true,
): RavenPlayerPostureTransition {
    val safeReturn = sanitizeReturnPosture(returnPosture)
    if (requested == RavenPlayerPosture.PIP) {
        if (!supportsPip) {
            return RavenPlayerPostureTransition(
                posture = current,
                returnPosture = safeReturn,
                dismissSheets = false,
                hideControls = false,
            )
        }
        val pipReturn = when (current) {
            RavenPlayerPosture.FULLSCREEN, RavenPlayerPosture.PIP -> safeReturn
            else -> current
        }
        return RavenPlayerPostureTransition(
            posture = RavenPlayerPosture.PIP,
            returnPosture = pipReturn,
            dismissSheets = true,
            hideControls = true,
        )
    }
    if (current == RavenPlayerPosture.PIP) {
        if (requested == RavenPlayerPosture.TABLETOP) {
            return RavenPlayerPostureTransition(
                posture = RavenPlayerPosture.PIP,
                returnPosture = safeReturn,
                dismissSheets = false,
                hideControls = true,
            )
        }
        val exitPosture = if (requested == RavenPlayerPosture.FULLSCREEN) safeReturn else requested
        return RavenPlayerPostureTransition(
            posture = exitPosture,
            returnPosture = safeReturn,
            dismissSheets = false,
            hideControls = false,
        )
    }
    if (current == RavenPlayerPosture.TABLETOP &&
        (requested == RavenPlayerPosture.PORTRAIT || requested == RavenPlayerPosture.LANDSCAPE)
    ) {
        return RavenPlayerPostureTransition(
            posture = RavenPlayerPosture.TABLETOP,
            returnPosture = safeReturn,
            dismissSheets = false,
            hideControls = false,
        )
    }
    val nextReturn = when (requested) {
        RavenPlayerPosture.FULLSCREEN -> if (current == RavenPlayerPosture.FULLSCREEN) safeReturn else current
        RavenPlayerPosture.PORTRAIT, RavenPlayerPosture.LANDSCAPE -> requested
        else -> safeReturn
    }
    return RavenPlayerPostureTransition(
        posture = requested,
        returnPosture = nextReturn,
        dismissSheets = false,
        hideControls = false,
    )
}

private fun sanitizeReturnPosture(posture: RavenPlayerPosture): RavenPlayerPosture =
    if (posture == RavenPlayerPosture.FULLSCREEN || posture == RavenPlayerPosture.PIP) {
        RavenPlayerPosture.PORTRAIT
    } else {
        posture
    }

/**
 * Returns `true` when player overlay controls may auto-hide after inactivity.
 * TalkBack / touch exploration always disables control auto-hiding.
 */
fun shouldAutoHidePlayerControls(
    posture: RavenPlayerPosture,
    touchExplorationEnabled: Boolean,
): Boolean = !touchExplorationEnabled &&
    (posture == RavenPlayerPosture.FULLSCREEN || posture == RavenPlayerPosture.TABLETOP)

/**
 * Disambiguates horizontal timeline scrubbing from vertical brightness/volume drags.
 * Returns `true` only when horizontal travel reaches at least `4dp` and dominates vertical travel.
 */
fun shouldTreatScrubberGestureAsSeek(
    horizontalDeltaDp: Float,
    verticalDeltaDp: Float,
): Boolean {
    val absHorizontal = abs(horizontalDeltaDp)
    return absHorizontal >= RAVEN_SCRUBBER_HORIZONTAL_THRESHOLD_DP &&
        absHorizontal >= abs(verticalDeltaDp)
}
