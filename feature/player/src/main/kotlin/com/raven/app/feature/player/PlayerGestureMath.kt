package com.raven.app.feature.player

import androidx.compose.runtime.getValue
import kotlin.math.abs
import com.raven.app.core.model.PlayerGestureLimits

/**
 * Horizontal zone classification for double-tap playback gestures:
 * left 40% rewind, center 20% fullscreen toggle, right 40% forward.
 */
enum class PlayerTapZone {
    LEFT_REWIND,
    CENTER_FULLSCREEN,
    RIGHT_FORWARD,
}

fun classifyTapZone(xFraction: Float): PlayerTapZone {
    val clamped = if (xFraction.isFinite()) xFraction.coerceIn(0f, 1f) else 0.5f
    return when {
        clamped < 0.40f -> PlayerTapZone.LEFT_REWIND
        clamped > 0.60f -> PlayerTapZone.RIGHT_FORWARD
        else -> PlayerTapZone.CENTER_FULLSCREEN
    }
}

fun computeHorizontalSeekTargetMs(
    startPositionMs: Long,
    durationMs: Long,
    deltaX: Float,
    surfaceWidthPx: Float,
    sensitivitySeconds: Int,
): Long {
    if (durationMs <= 0L) return 0L
    if (!deltaX.isFinite() || !surfaceWidthPx.isFinite() || surfaceWidthPx <= 0f) {
        return startPositionMs.coerceIn(0L, durationMs)
    }
    val spanMs = PlayerGestureLimits.clamp(sensitivitySeconds) * 1_000L
    val deltaMs = ((deltaX / surfaceWidthPx) * spanMs).toLong()
    return (startPositionMs + deltaMs).coerceIn(0L, durationMs)
}

fun computeVerticalRatio(
    startRatio: Float,
    deltaY: Float,
    surfaceHeightPx: Float,
    minRatio: Float = 0f,
    maxRatio: Float = 1f,
): Float {
    val safeStart = if (startRatio.isFinite()) startRatio.coerceIn(minRatio, maxRatio) else minRatio
    if (!deltaY.isFinite() || !surfaceHeightPx.isFinite() || surfaceHeightPx <= 0f) {
        return safeStart
    }
    val travelPx = (surfaceHeightPx * 0.72f).coerceAtLeast(1f)
    // Dragging upward (negative deltaY) increases brightness/volume
    val delta = -deltaY / travelPx
    return (safeStart + delta).coerceIn(minRatio, maxRatio)
}

fun formatSignedSecondsDelta(deltaMs: Long): String {
    val seconds = (deltaMs / 1_000L).toInt()
    return when {
        seconds > 0 -> "+${seconds}s"
        seconds < 0 -> "${seconds}s"
        else -> "0s"
    }
}

internal const val EDGE_DEAD_ZONE_DP: Float = 24f

internal const val LONG_PRESS_LOCK_UP_DRAG_DP: Float = 56f

internal const val LONG_PRESS_SPEED_STEP_DRAG_DP: Float = 54f

internal const val DOUBLE_TAP_CHAIN_WINDOW_MS: Long = 700L

internal val LONG_PRESS_SPEED_LADDER: List<Float> = listOf(1.5f, 2.0f, 3.0f)

/**
 * Returns `true` when `(x, y)` falls inside the four-edge dead-zone so system edge-back gestures
 * and notification shade pulls are never hijacked by seek/brightness/volume swipes.
 */
fun isInEdgeDeadZone(
    x: Float,
    y: Float,
    widthPx: Float,
    heightPx: Float,
    edgeInsetPx: Float,
): Boolean {
    if (!x.isFinite() || !y.isFinite() || widthPx <= 0f || heightPx <= 0f || edgeInsetPx <= 0f) return false
    val inset = minOf(edgeInsetPx, minOf(widthPx, heightPx) * 0.20f)
    return x < inset || x > widthPx - inset || y < inset || y > heightPx - inset
}

/** Returns `true` when an upward drag during long-press exceeds the lock threshold (`dy < -56dp`). */
fun shouldLockLongPressSpeed(deltaY: Float, lockThresholdPx: Float): Boolean =
    deltaY.isFinite() && lockThresholdPx > 0f && deltaY < -lockThresholdPx

/**
 * Steps through `1.5x / 2.0x / 3.0x` based on horizontal drag displacement during long-press speed.
 */
fun resolveLongPressSpeedStep(
    baseSpeed: Float,
    deltaX: Float,
    stepWidthPx: Float,
    ladder: List<Float> = LONG_PRESS_SPEED_LADDER,
): Float {
    if (ladder.isEmpty()) return baseSpeed
    val baseIndex = ladder.indices.minByOrNull { abs(ladder[it] - baseSpeed) } ?: 1
    if (!deltaX.isFinite() || stepWidthPx <= 0f) return ladder[baseIndex]
    val stepShift = (deltaX / stepWidthPx).toInt()
    val targetIndex = (baseIndex + stepShift).coerceIn(0, ladder.lastIndex)
    return ladder[targetIndex]
}

/**
 * Pure accumulator for consecutive left/right double-tap skips within a `700ms` chain window
 * (`+10s -> +20s -> +30s`).
 */
class DoubleTapSkipAccumulator(
    private val windowMs: Long = DOUBLE_TAP_CHAIN_WINDOW_MS,
) {
    private var lastZone: PlayerTapZone? = null
    private var lastEventTimeMs: Long = Long.MIN_VALUE
    private var accumulatedSeconds: Int = 0
    private var pulseCount: Int = 0

    data class SkipResult(
        val forward: Boolean,
        val totalSeconds: Int,
        val pulseKey: Int,
    )

    fun recordSkip(zone: PlayerTapZone, stepSeconds: Int, nowMs: Long): SkipResult {
        val safeStep = stepSeconds.coerceAtLeast(1)
        val withinWindow = lastZone == zone &&
            lastEventTimeMs != Long.MIN_VALUE &&
            (nowMs - lastEventTimeMs) in 0L..windowMs
        accumulatedSeconds = if (withinWindow) accumulatedSeconds + safeStep else safeStep
        lastZone = zone
        lastEventTimeMs = nowMs
        pulseCount += 1
        return SkipResult(
            forward = zone == PlayerTapZone.RIGHT_FORWARD,
            totalSeconds = accumulatedSeconds,
            pulseKey = pulseCount,
        )
    }

    fun isChainActive(zone: PlayerTapZone, nowMs: Long): Boolean =
        lastZone == zone &&
            lastEventTimeMs != Long.MIN_VALUE &&
            (nowMs - lastEventTimeMs) in 0L..windowMs

    fun reset() {
        lastZone = null
        lastEventTimeMs = Long.MIN_VALUE
        accumulatedSeconds = 0
    }
}
