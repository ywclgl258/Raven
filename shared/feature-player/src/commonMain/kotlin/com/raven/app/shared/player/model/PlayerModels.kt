package com.raven.app.shared.player.model

import com.raven.app.shared.bridge.port.VideoAbLoop

/** Speed preset ladder shared across mobile and desktop player controls. */
val PLAYER_SPEED_PRESETS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

const val PLAYER_MIN_SPEED: Float = 0.25f
const val PLAYER_MAX_SPEED: Float = 4.0f
const val PLAYER_MIN_VOLUME_BOOST: Int = 100
const val PLAYER_MAX_VOLUME_BOOST: Int = 200
const val PLAYER_MIN_SUB_OFFSET_MS: Int = -5000
const val PLAYER_MAX_SUB_OFFSET_MS: Int = 5000
const val PLAYER_DEFAULT_SEEK_STEP_MS: Long = 10_000L

/** Local intro/outro skip thresholds for the active video work. */
data class IntroOutroSkipRule(
    val introEndMs: Long? = null,
    val outroStartMs: Long? = null,
    val autoSkipIntro: Boolean = false,
    val autoSkipOutro: Boolean = false,
)

/** Which skippable segment the current playback cursor occupies. */
enum class SkipSegmentKind {
    INTRO,
    OUTRO,
}

/** Keyboard shortcut actions handled by `:shared:feature-player`. */
enum class PlayerKeyAction {
    TOGGLE_PLAY_PAUSE,
    SEEK_BACK,
    SEEK_FORWARD,
    SPEED_UP,
    SPEED_DOWN,
    VOLUME_UP,
    VOLUME_DOWN,
    TOGGLE_MUTE,
    MARK_AB_POINT,
    CLEAR_AB_LOOP,
    TOGGLE_HUD,
    SKIP_ACTIVE_SEGMENT,
}

/** Evaluates whether [positionMs] falls inside the configured intro or outro segment. */
fun evaluateSkipSegment(
    positionMs: Long,
    durationMs: Long,
    rule: IntroOutroSkipRule,
): SkipSegmentKind? {
    val introEnd = rule.introEndMs
    if (introEnd != null && introEnd > 0L && positionMs in 0L until introEnd) {
        return SkipSegmentKind.INTRO
    }
    val outroStart = rule.outroStartMs
    if (outroStart != null && durationMs > outroStart && positionMs in outroStart until durationMs) {
        return SkipSegmentKind.OUTRO
    }
    return null
}

/** Returns the loop start timestamp when [positionMs] reaches or passes [abLoop].endMs. */
fun evaluateAbLoopJump(positionMs: Long, abLoop: VideoAbLoop?): Long? {
    if (abLoop == null) return null
    return if (positionMs >= abLoop.endMs) abLoop.startMs else null
}

/** Formats milliseconds into tabular `MM:SS` or `HH:MM:SS` timecode. */
fun formatPlaybackTime(ms: Long): String {
    val safeSec = (ms.coerceAtLeast(0L)) / 1000L
    val hours = safeSec / 3600L
    val minutes = (safeSec % 3600L) / 60L
    val seconds = safeSec % 60L
    val mm = minutes.toString().padStart(2, '0')
    val ss = seconds.toString().padStart(2, '0')
    return if (hours > 0L) "$hours:$mm:$ss" else "$mm:$ss"
}
