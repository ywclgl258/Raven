package com.raven.app.core.designsystem.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

internal fun ravenMediaChromeEnter(motionReduced: Boolean): EnterTransition =
    if (motionReduced) EnterTransition.None else fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing))

internal fun ravenMediaChromeExit(motionReduced: Boolean): ExitTransition =
    if (motionReduced) ExitTransition.None else fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing))

internal fun ravenOverlayFadeEnter(
    motionReduced: Boolean,
    durationMillis: Int = RavenMotion.CHIP_TRANSITION_DURATION_MS,
): EnterTransition = if (motionReduced) {
    EnterTransition.None
} else {
    fadeIn(tween(durationMillis = durationMillis.coerceAtLeast(1), easing = RavenMotion.HarmonyDecelerationEasing))
}

internal fun ravenOverlayFadeExit(
    motionReduced: Boolean,
    durationMillis: Int = RavenMotion.MICRO_TRANSITION_DURATION_MS,
): ExitTransition = if (motionReduced) {
    ExitTransition.None
} else {
    fadeOut(tween(durationMillis = durationMillis.coerceAtLeast(1), easing = RavenMotion.HarmonyDecelerationEasing))
}

internal fun ravenSectionExpandEnter(
    motionReduced: Boolean,
    durationMillis: Int = RavenMotion.CHIP_TRANSITION_DURATION_MS,
): EnterTransition = if (motionReduced) {
    EnterTransition.None
} else {
    val safeDuration = durationMillis.coerceAtLeast(1)
    expandVertically(
        animationSpec = tween(durationMillis = safeDuration, easing = RavenMotion.HarmonyDecelerationEasing),
    ) + fadeIn(
        animationSpec = tween(durationMillis = safeDuration, easing = RavenMotion.HarmonyDecelerationEasing),
    )
}

internal fun ravenSectionExpandExit(
    motionReduced: Boolean,
    durationMillis: Int = RavenMotion.CHIP_TRANSITION_DURATION_MS,
): ExitTransition = if (motionReduced) {
    ExitTransition.None
} else {
    val safeDuration = durationMillis.coerceAtLeast(1)
    val fadeDuration = (safeDuration * 0.78f).roundToInt().coerceAtLeast(1)
    shrinkVertically(
        animationSpec = tween(durationMillis = safeDuration, easing = RavenMotion.HarmonyDecelerationEasing),
    ) + fadeOut(
        animationSpec = tween(durationMillis = fadeDuration, easing = RavenMotion.HarmonyDecelerationEasing),
    )
}

internal fun ravenChipColorTween(
    motionReduced: Boolean = false,
    durationMillis: Int = RavenMotion.CHIP_TRANSITION_DURATION_MS,
): FiniteAnimationSpec<Color> = if (motionReduced) {
    snap()
} else {
    tween(
        durationMillis = durationMillis.coerceAtLeast(1),
        easing = RavenMotion.HarmonyDecelerationEasing,
    )
}

internal fun ravenNavTransitionSpec(
    durationMillis: Int = RavenMotion.NAV_TRANSITION_DURATION_MS,
): TweenSpec<Float> = tween(
    durationMillis = durationMillis.coerceAtLeast(1),
    easing = RavenMotion.HarmonyDecelerationEasing,
)

internal fun ravenRouteFadeEnter(
    motionReduced: Boolean,
    durationMillis: Int = RavenMotion.NAV_TRANSITION_DURATION_MS,
): EnterTransition = if (motionReduced) {
    EnterTransition.None
} else {
    fadeIn(animationSpec = ravenNavTransitionSpec(durationMillis))
}

internal fun ravenRouteFadeExit(
    motionReduced: Boolean,
    durationMillis: Int = RavenMotion.NAV_TRANSITION_DURATION_MS,
): ExitTransition = if (motionReduced) {
    ExitTransition.None
} else {
    fadeOut(animationSpec = ravenNavTransitionSpec(durationMillis))
}
