package com.raven.app

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import com.raven.app.core.designsystem.theme.RavenMotion

private val routePushFadeSpec = tween<Float>(
    durationMillis = RavenMotion.TAB_TRANSITION_DURATION_MS,
    easing = RavenMotion.HarmonyDecelerationEasing,
)

private val routePopFadeSpec = tween<Float>(
    durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
    easing = RavenMotion.HarmonyDecelerationEasing,
)

internal val ravenPushFade: EnterTransition = fadeIn(animationSpec = routePushFadeSpec)
internal val ravenPopFade: ExitTransition = fadeOut(animationSpec = routePopFadeSpec)
