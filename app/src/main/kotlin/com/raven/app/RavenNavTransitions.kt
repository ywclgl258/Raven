package com.raven.app

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.RavenRoute

internal fun NavDestination.isImmersiveModalDestination(): Boolean =
    hasRoute<RavenRoute.Reader>() || hasRoute<RavenRoute.GalleryDetail>()

internal fun ravenTabEnterTransition(): EnterTransition =
    fadeIn(
        animationSpec = tween(
            durationMillis = RavenMotion.TAB_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + scaleIn(
        initialScale = RavenMotion.TAB_ENTER_INITIAL_SCALE,
        animationSpec = tween(
            durationMillis = RavenMotion.TAB_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    )

internal fun ravenTabExitTransition(): ExitTransition =
    fadeOut(
        animationSpec = tween(
            durationMillis = RavenMotion.TAB_TRANSITION_DURATION_MS - 40,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    )

internal fun ravenPushEnterTransition(): EnterTransition =
    slideInHorizontally(
        animationSpec = tween(
            durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        initialOffsetX = { fullWidth -> fullWidth },
    ) + fadeIn(
        animationSpec = tween(
            durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS / 2,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        initialAlpha = 0.85f,
    )

internal fun ravenPushParentExitTransition(): ExitTransition =
    slideOutHorizontally(
        animationSpec = tween(
            durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        targetOffsetX = RavenMotion::computeNavPushParentExitOffset,
    ) + scaleOut(
        targetScale = RavenMotion.PUSH_PARENT_EXIT_SCALE,
        animationSpec = tween(
            durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + fadeOut(
        animationSpec = tween(
            durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        targetAlpha = RavenMotion.PUSH_EXIT_ALPHA,
    )

internal fun ravenPopParentEnterTransition(): EnterTransition =
    slideInHorizontally(
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        initialOffsetX = RavenMotion::computeNavPopParentEnterOffset,
    ) + scaleIn(
        initialScale = RavenMotion.PUSH_PARENT_EXIT_SCALE,
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + fadeIn(
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        initialAlpha = RavenMotion.PUSH_EXIT_ALPHA,
    )

internal fun ravenPopExitTransition(): ExitTransition =
    slideOutHorizontally(
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        targetOffsetX = { fullWidth -> fullWidth },
    ) + fadeOut(
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        targetAlpha = 0.85f,
    )

internal fun ravenGalleryToReaderEnterTransition(): EnterTransition =
    scaleIn(
        initialScale = 0.96f,
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_ENTER_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + fadeIn(
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_ENTER_DURATION_MS - 40,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    )

internal fun ravenReaderToGalleryExitTransition(): ExitTransition =
    scaleOut(
        targetScale = 0.96f,
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_EXIT_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + fadeOut(
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_EXIT_DURATION_MS - 30,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    )

internal fun ravenModalEnterTransition(): EnterTransition =
    slideInVertically(
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_ENTER_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        initialOffsetY = { fullHeight -> fullHeight / 14 },
    ) + scaleIn(
        initialScale = RavenMotion.MODAL_INITIAL_SCALE,
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_ENTER_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + fadeIn(
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_ENTER_DURATION_MS - 60,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    )

internal fun ravenModalParentExitTransition(): ExitTransition =
    scaleOut(
        targetScale = RavenMotion.PUSH_PARENT_EXIT_SCALE,
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_ENTER_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + fadeOut(
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_ENTER_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        targetAlpha = RavenMotion.PUSH_EXIT_ALPHA,
    )

internal fun ravenModalParentEnterTransition(): EnterTransition =
    scaleIn(
        initialScale = RavenMotion.PUSH_PARENT_EXIT_SCALE,
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_EXIT_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + fadeIn(
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_EXIT_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        initialAlpha = RavenMotion.PUSH_EXIT_ALPHA,
    )

internal fun ravenModalExitTransition(): ExitTransition =
    slideOutVertically(
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_EXIT_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        targetOffsetY = { fullHeight -> fullHeight / 14 },
    ) + scaleOut(
        targetScale = RavenMotion.MODAL_INITIAL_SCALE,
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_EXIT_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + fadeOut(
        animationSpec = tween(
            durationMillis = RavenMotion.MODAL_EXIT_DURATION_MS - 30,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    )
