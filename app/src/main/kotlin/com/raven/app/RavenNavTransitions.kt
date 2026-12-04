package com.raven.app

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import com.raven.app.core.designsystem.theme.RavenMotion

// Single-point route fade spec aligned to 180ms + HarmonyDecelerationEasing;
// swap to RavenMotion.NAV_TRANSITION_DURATION_MS / routeFadeEnter/Exit once designsystem merges.
private val routeFadeSpec = tween<Float>(
    durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
    easing = RavenMotion.HarmonyDecelerationEasing,
)

internal val ravenPushFade: EnterTransition = fadeIn(animationSpec = routeFadeSpec)
internal val ravenPopFade: ExitTransition = fadeOut(animationSpec = routeFadeSpec)
