package com.raven.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.navigation.NavBackStackEntry
import com.raven.app.core.designsystem.theme.RavenMotion

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.ravenPushEnterTransition(
    motionReduced: Boolean,
): EnterTransition = if (usesRouteFade(motionReduced)) RavenMotion.routeFadeEnter() else EnterTransition.None

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.ravenPushExitTransition(
    motionReduced: Boolean,
): ExitTransition = if (usesRouteFade(motionReduced)) {
    // Keep the previous page fully visible until the incoming page covers it.
    ExitTransition.KeepUntilTransitionsFinished
} else {
    ExitTransition.None
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.ravenPopExitTransition(
    motionReduced: Boolean,
): ExitTransition = if (usesRouteFade(motionReduced)) RavenMotion.routeFadeExit() else ExitTransition.None

private fun AnimatedContentTransitionScope<NavBackStackEntry>.usesRouteFade(motionReduced: Boolean): Boolean =
    !motionReduced && !isTopLevelSwitch()

private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTopLevelSwitch(): Boolean =
    (initialState.resolveTopLevelDestination() != null) && (targetState.resolveTopLevelDestination() != null)
