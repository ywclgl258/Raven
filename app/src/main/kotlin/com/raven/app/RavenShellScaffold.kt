package com.raven.app

import android.os.Build
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import com.raven.app.core.designsystem.component.RavenAdaptiveScaffold
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute

@Composable
internal fun RavenShellScaffold(
    navController: NavHostController,
    selectTopDestination: (RavenTopDestination) -> Unit,
    unreadInboxCount: Int,
    isIncognito: Boolean,
    onExitIncognito: (() -> Unit)?,
    modifier: Modifier,
    content: @Composable (String?) -> Unit,
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val activeTopDestination: RavenTopDestination? =
        if (navBackStackEntry == null) {
            RavenTopDestination.HOME
        } else {
            navBackStackEntry?.resolveTopLevelDestination()
        }

    var lastTopDestination by rememberSaveable { mutableStateOf(RavenTopDestination.HOME) }
    LaunchedEffect(activeTopDestination) {
        if (activeTopDestination != null) {
            lastTopDestination = activeTopDestination
        }
    }
    val badges = remember(unreadInboxCount) {
        if (unreadInboxCount > 0) mapOf(RavenTopDestination.PROFILE to unreadInboxCount) else emptyMap()
    }

    RavenAdaptiveScaffold(
        currentDestination = activeTopDestination ?: lastTopDestination,
        onDestinationSelected = selectTopDestination,
        showNavigation = activeTopDestination != null,
        badges = badges,
        isIncognito = isIncognito,
        onExitIncognito = onExitIncognito,
        // 音声后台播放时的底部迷你控制栏；音声详情页自身隐藏（详情页已有完整控制台）。
        bottomOverlay = { applyNavigationBarsPadding ->
            AudioMiniBar(
                visible = currentDestination?.hasRoute<RavenRoute.AudioWork>() != true,
                applyNavigationBarsPadding = applyNavigationBarsPadding,
                onOpen = { route ->
                    navController.navigate(route) { launchSingleTop = true }
                },
            )
        },
        modifier = modifier.fillMaxSize(),
    ) {
        content(navBackStackEntry?.id)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun RavenRouteHost(
    navController: NavHostController,
    routeKey: String?,
    graph: NavGraphBuilder.() -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    val predictiveBackSpec = remember(motionReduced) {
        WindowExperienceController.resolvePredictiveBackTransitionSpec(
            sdkInt = Build.VERSION.SDK_INT,
            motionReduced = motionReduced,
        )
    }
    val navHostBlock: @Composable () -> Unit = {
        NavHost(
            navController = navController,
            startDestination = RavenRoute.Home,
            enterTransition = { ravenEnterTransition(motionReduced) },
            exitTransition = { ravenExitTransition(motionReduced) },
            popEnterTransition = { ravenPopEnterTransition(motionReduced) },
            popExitTransition = { ravenPopExitTransition(motionReduced, predictiveBackSpec) },
            modifier = Modifier.fillMaxSize().background(LocalRavenColors.current.canvas),
            builder = graph,
        )
    }
    RouteTransitionFrameRateHost(routeKey = routeKey) {
        if (motionReduced) {
            CompositionLocalProvider(LocalRavenSharedTransitionScope provides null) {
                navHostBlock()
            }
        } else {
            SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalRavenSharedTransitionScope provides this) {
                    navHostBlock()
                }
            }
        }
    }
}

/**
 * Votes peak refresh over the nav host for one route-transition window. Touch boost already covers
 * taps inside the app window, but 3-button-nav back, hardware keys, deep links and programmatic
 * navigation start push/pop/shared-element transitions without it, and ARR panels would otherwise
 * render those large animations at the default (often 60Hz) category.
 */
@Composable
private fun RouteTransitionFrameRateHost(routeKey: Any?, content: @Composable () -> Unit) {
    val boosting = rememberRavenMotionBoost(trigger = routeKey)
    Box(modifier = Modifier.fillMaxSize().ravenMotionFrameRate(active = boosting)) {
        content()
    }
}

@Composable
internal fun AnimatedVisibilityScope.WithRavenAnimatedVisibilityScope(
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalRavenAnimatedVisibilityScope provides this, content = content)
}
