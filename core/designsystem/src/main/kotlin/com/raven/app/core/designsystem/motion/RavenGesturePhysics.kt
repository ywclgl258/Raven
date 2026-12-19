package com.raven.app.core.designsystem.motion

import kotlin.math.abs

/** Constants for the v4.0 1:1 gesture physics: edge rubber band and velocity-projected release. */
object RavenGesturePhysics {
    const val RUBBER_BAND_COEFFICIENT: Float = 0.55f
    const val VELOCITY_WINDOW_MS: Long = 100L
    const val RELEASE_PROJECTION_MS: Long = 160L
    const val MIN_FLING_VELOCITY_PX_PER_SEC: Float = 120f
    const val MAX_VELOCITY_SAMPLES: Int = 12
}

/**
 * Resists an overshoot past a drag edge with the iOS rubber-band curve.
 * Returns the resisted distance in px (same sign as [overshootPx]).
 */
fun applyRavenRubberBand(
    overshootPx: Float,
    dimensionPx: Float,
    coefficient: Float = RavenGesturePhysics.RUBBER_BAND_COEFFICIENT,
): Float {
    if (!overshootPx.isFinite() || overshootPx == 0f) return 0f
    if (!dimensionPx.isFinite() || dimensionPx <= 0f) return 0f
    val safeCoefficient = if (coefficient.isFinite() && coefficient > 0f) {
        coefficient
    } else {
        RavenGesturePhysics.RUBBER_BAND_COEFFICIENT
    }
    val distance = abs(overshootPx)
    val resisted = (1f - 1f / ((distance * safeCoefficient / dimensionPx) + 1f)) * dimensionPx
    return if (overshootPx > 0f) resisted else -resisted
}

/** Applies rubber-band resistance to [value] dragged past [minValue] or [maxValue]. */
fun applyRavenRubberBandRange(
    value: Float,
    minValue: Float,
    maxValue: Float,
    dimensionPx: Float,
    coefficient: Float = RavenGesturePhysics.RUBBER_BAND_COEFFICIENT,
): Float {
    if (!value.isFinite()) return minValue
    if (maxValue <= minValue) return minValue
    if (!dimensionPx.isFinite() || dimensionPx <= 0f) return value.coerceIn(minValue, maxValue)
    return when {
        value < minValue -> {
            val overshootPx = (value - minValue) * dimensionPx
            minValue + applyRavenRubberBand(overshootPx, dimensionPx, coefficient) / dimensionPx
        }
        value > maxValue -> {
            val overshootPx = (value - maxValue) * dimensionPx
            maxValue + applyRavenRubberBand(overshootPx, dimensionPx, coefficient) / dimensionPx
        }
        else -> value
    }
}

/**
 * Grab offset (px) between the pointer and the draggable thumb. Grabbing within [grabRadiusPx]
 * keeps the thumb anchored under the finger; grabbing elsewhere maps the pointer 1:1 absolutely.
 */
fun resolveRavenGrabOffsetPx(pointerPx: Float, thumbPx: Float, grabRadiusPx: Float): Float {
    if (!pointerPx.isFinite() || !thumbPx.isFinite() || !grabRadiusPx.isFinite() || grabRadiusPx <= 0f) return 0f
    return if (abs(pointerPx - thumbPx) <= grabRadiusPx) pointerPx - thumbPx else 0f
}

/** Rolling pointer velocity tracker over a short time window (px/s). */
class RavenVelocityTracker(
    private val windowMs: Long = RavenGesturePhysics.VELOCITY_WINDOW_MS,
) {
    data class PointerSample(val positionPx: Float, val timestampMs: Long)

    private val samples = ArrayList<PointerSample>(RavenGesturePhysics.MAX_VELOCITY_SAMPLES)

    fun reset() {
        samples.clear()
    }

    fun addSample(positionPx: Float, timestampMs: Long) {
        if (!positionPx.isFinite()) return
        val lastTimestamp = samples.lastOrNull()?.timestampMs
        if (lastTimestamp != null && timestampMs < lastTimestamp) samples.clear()
        samples += PointerSample(positionPx, timestampMs)
        val cutoff = timestampMs - windowMs
        while (samples.size > 2 && samples.first().timestampMs < cutoff) samples.removeAt(0)
        while (samples.size > RavenGesturePhysics.MAX_VELOCITY_SAMPLES) samples.removeAt(0)
    }

    fun velocityPxPerSecond(): Float {
        if (samples.size < 2) return 0f
        val first = samples.first()
        val last = samples.last()
        val elapsedMs = last.timestampMs - first.timestampMs
        if (elapsedMs <= 0L) return 0f
        return (last.positionPx - first.positionPx) * 1000f / elapsedMs.toFloat()
    }
}

/**
 * Projects the released value forward by pointer velocity so a quick flick carries through.
 * [valueSpan] is the value delta covered by one full [dimensionPx] of pointer travel.
 */
fun projectRavenReleaseValue(
    currentValue: Float,
    velocityPxPerSecond: Float,
    dimensionPx: Float,
    valueSpan: Float,
    minValue: Float,
    maxValue: Float,
    projectionMs: Long = RavenGesturePhysics.RELEASE_PROJECTION_MS,
    minFlingVelocityPxPerSec: Float = RavenGesturePhysics.MIN_FLING_VELOCITY_PX_PER_SEC,
): Float {
    val clampedCurrent = (if (currentValue.isFinite()) currentValue else minValue).coerceIn(minValue, maxValue)
    if (!velocityPxPerSecond.isFinite() || !dimensionPx.isFinite() || dimensionPx <= 0f) return clampedCurrent
    if (!valueSpan.isFinite() || valueSpan <= 0f) return clampedCurrent
    if (abs(velocityPxPerSecond) < minFlingVelocityPxPerSec) return clampedCurrent
    val projected = clampedCurrent +
        (velocityPxPerSecond * (projectionMs / 1000f) / dimensionPx) * valueSpan
    return projected.coerceIn(minValue, maxValue)
}