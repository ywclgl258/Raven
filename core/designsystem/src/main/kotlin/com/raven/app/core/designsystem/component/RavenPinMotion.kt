package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

private const val PIN_SHAKE_INITIAL_VELOCITY_DP_PER_SEC: Float = 960f
private const val PIN_SHAKE_DAMPING_RATIO: Float = 0.24f
private const val PIN_SHAKE_STIFFNESS: Float = 2200f
private const val PIN_SHAKE_VISIBILITY_THRESHOLD_PX: Float = 0.5f

private const val PIN_DOT_FILLED_SCALE: Float = 1.15f
private const val PIN_DOT_EMPTY_SCALE: Float = 0.88f
private const val PIN_DOT_ERROR_SCALE: Float = 0.94f

/**
 * Physical damped-spring specification for PIN entry error rejection shake.
 * Uses a high-stiffness, low-damping spring kicked by [initialVelocityDpPerSec] back to `0f`,
 * or disables motion completely when [active] is false under reduced motion.
 */
@Immutable
data class PinErrorShakeSpec(
    val active: Boolean,
    val initialVelocityDpPerSec: Float,
    val dampingRatio: Float,
    val stiffness: Float,
    val visibilityThresholdPx: Float,
)

/** Resolves the damped-spring error shake spec while honoring [motionReduced]. */
fun resolvePinErrorShakeSpec(motionReduced: Boolean): PinErrorShakeSpec =
    if (motionReduced) {
        PinErrorShakeSpec(
            active = false,
            initialVelocityDpPerSec = 0f,
            dampingRatio = 1f,
            stiffness = 1f,
            visibilityThresholdPx = PIN_SHAKE_VISIBILITY_THRESHOLD_PX,
        )
    } else {
        PinErrorShakeSpec(
            active = true,
            initialVelocityDpPerSec = PIN_SHAKE_INITIAL_VELOCITY_DP_PER_SEC,
            dampingRatio = PIN_SHAKE_DAMPING_RATIO,
            stiffness = PIN_SHAKE_STIFFNESS,
            visibilityThresholdPx = PIN_SHAKE_VISIBILITY_THRESHOLD_PX,
        )
    }

/** Resolves the target scale for an individual PIN indicator dot. */
fun resolvePinDotScaleTarget(
    filled: Boolean,
    hasError: Boolean,
): Float = when {
    filled -> PIN_DOT_FILLED_SCALE
    hasError -> PIN_DOT_ERROR_SCALE
    else -> PIN_DOT_EMPTY_SCALE
}

/** Computes how many PIN indicator dot slots should be displayed for the current input length. */
fun computePinDotSlotCount(
    pinLength: Int,
    minPinLength: Int,
    maxPinLength: Int,
): Int {
    val safeMin = minPinLength.coerceAtLeast(1)
    val safeMax = maxPinLength.coerceAtLeast(safeMin)
    return maxOf(safeMin, pinLength.coerceAtLeast(0)).coerceAtMost(safeMax)
}

/** Validates whether a PIN candidate length is within the inclusive `[minPinLength, maxPinLength]` range. */
fun isValidPinLength(
    pinLength: Int,
    minPinLength: Int,
    maxPinLength: Int,
): Boolean {
    val safeMin = minPinLength.coerceAtLeast(1)
    val safeMax = maxPinLength.coerceAtLeast(safeMin)
    return pinLength in safeMin..safeMax
}

@Composable
internal fun rememberPinErrorShake(errorShakeTrigger: Int, motionReduced: Boolean): Animatable<Float, AnimationVector1D> {
    val density = LocalDensity.current
    val shakeOffsetPx = remember { Animatable(0f) }
    LaunchedEffect(errorShakeTrigger) {
        if (errorShakeTrigger <= 0) return@LaunchedEffect
        val shakeSpec = resolvePinErrorShakeSpec(motionReduced = motionReduced)
        if (!shakeSpec.active) {
            shakeOffsetPx.snapTo(0f)
            return@LaunchedEffect
        }
        val velocityPx = with(density) { shakeSpec.initialVelocityDpPerSec.dp.toPx() }
        shakeOffsetPx.snapTo(0f)
        shakeOffsetPx.animateTo(
            targetValue = 0f,
            animationSpec = spring(
                dampingRatio = shakeSpec.dampingRatio,
                stiffness = shakeSpec.stiffness,
                visibilityThreshold = shakeSpec.visibilityThresholdPx,
            ),
            initialVelocity = velocityPx,
        )
    }
    return shakeOffsetPx
}
