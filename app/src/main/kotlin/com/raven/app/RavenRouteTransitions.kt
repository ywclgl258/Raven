package com.raven.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.RavenRoute

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.ravenEnterTransition(
    motionReduced: Boolean,
): EnterTransition {
    val fromIdx = initialState.topLevelTabIndex()
    val toIdx = targetState.topLevelTabIndex()
    return when {
        motionReduced -> EnterTransition.None
        fromIdx != null && toIdx != null -> {
            ravenTabEnterTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
        }
        targetState.isTopLevelTabDestination() -> ravenTabEnterTransition(direction = 0)
        initialState.destination.hasRoute<RavenRoute.GalleryDetail>() &&
            targetState.destination.hasRoute<RavenRoute.Reader>() -> ravenGalleryToReaderEnterTransition()
        targetState.destination.isImmersiveModalDestination() -> ravenModalEnterTransition()
        else -> ravenPushEnterTransition()
    }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.ravenExitTransition(
    motionReduced: Boolean,
): ExitTransition {
    val fromIdx = initialState.topLevelTabIndex()
    val toIdx = targetState.topLevelTabIndex()
    return when {
        motionReduced -> ExitTransition.None
        fromIdx != null && toIdx != null -> {
            ravenTabExitTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
        }
        targetState.isTopLevelTabDestination() -> ravenTabExitTransition(direction = 0)
        initialState.destination.hasRoute<RavenRoute.GalleryDetail>() &&
            targetState.destination.hasRoute<RavenRoute.Reader>() -> ravenModalParentExitTransition()
        targetState.destination.isImmersiveModalDestination() -> ravenModalParentExitTransition()
        else -> ravenPushParentExitTransition()
    }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.ravenPopEnterTransition(
    motionReduced: Boolean,
): EnterTransition {
    val fromIdx = initialState.topLevelTabIndex()
    val toIdx = targetState.topLevelTabIndex()
    return when {
        motionReduced -> EnterTransition.None
        fromIdx != null && toIdx != null -> {
            ravenTabEnterTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
        }
        initialState.destination.hasRoute<RavenRoute.Reader>() &&
            targetState.destination.hasRoute<RavenRoute.GalleryDetail>() -> ravenModalParentEnterTransition()
        initialState.destination.isImmersiveModalDestination() -> ravenModalParentEnterTransition()
        else -> ravenPopParentEnterTransition()
    }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.ravenPopExitTransition(
    motionReduced: Boolean,
    predictiveBackSpec: PredictiveBackTransitionSpec,
): ExitTransition {
    val fromIdx = initialState.topLevelTabIndex()
    val toIdx = targetState.topLevelTabIndex()
    return when {
        motionReduced -> ExitTransition.None
        fromIdx != null && toIdx != null -> {
            ravenTabExitTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
        }
        initialState.destination.hasRoute<RavenRoute.Reader>() &&
            targetState.destination.hasRoute<RavenRoute.GalleryDetail>() -> ravenReaderToGalleryExitTransition()
        initialState.destination.isImmersiveModalDestination() -> ravenModalExitTransition()
        predictiveBackSpec.usePredictiveScale -> ravenPredictivePopExitTransition(predictiveBackSpec)
        else -> ravenPopExitTransition()
    }
}

/**
 * Android 14+ predictive-back pop-exit transition: scales down smoothly while sliding partially
 * along the back gesture so the underlying screen reveals naturally under seekable gesture tracking.
 */
private fun ravenPredictivePopExitTransition(
    spec: PredictiveBackTransitionSpec,
): ExitTransition {
    val divisor = spec.exitSlideDivisor.coerceAtLeast(1)
    return scaleOut(
        targetScale = spec.exitTargetScale,
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + slideOutHorizontally(
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        targetOffsetX = { fullWidth -> fullWidth / divisor },
    ) + fadeOut(
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        targetAlpha = spec.exitTargetAlpha,
    )
}
