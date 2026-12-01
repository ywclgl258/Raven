package com.raven.app

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut

private val routeFadeSpec = tween<Float>(durationMillis = 180, easing = FastOutSlowInEasing)

internal val ravenPushFade: EnterTransition = fadeIn(animationSpec = routeFadeSpec)
internal val ravenPopFade: ExitTransition = fadeOut(animationSpec = routeFadeSpec)
