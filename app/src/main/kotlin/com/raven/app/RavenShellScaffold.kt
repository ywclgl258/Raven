package com.raven.app

import androidx.compose.animation.EnterTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.raven.app.core.designsystem.state.enumStateSaver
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
    hostSnackbarState: SnackbarHostState?,
    modifier: Modifier = Modifier,
    content: @Composable (String?) -> Unit,
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isReader = currentDestination?.hasRoute<RavenRoute.Reader>() == true

    val activeTopDestination: RavenTopDestination? =
        if (navBackStackEntry == null) {
            RavenTopDestination.HOME
        } else {
            navBackStackEntry?.resolveTopLevelDestination()
        }

    var lastTopDestination by rememberSaveable(saver = enumStateSaver(RavenTopDestination.entries)) {
        mutableStateOf(RavenTopDestination.HOME)
    }
    var lastTransitionKey by remember { mutableStateOf<String?>(null) }
    var wasOnTopLevel by remember { mutableStateOf(true) }
    LaunchedEffect(activeTopDestination, navBackStackEntry?.id) {
        val isTopLevel = activeTopDestination != null
        if (activeTopDestination != null) {
            lastTopDestination = activeTopDestination
        }
        // Top-level tab switches use EnterTransition.None/ExitTransition.None; only boost refresh
        // rate on actual push/pop route fades involving non-top-level destinations.
        if (!isTopLevel || !wasOnTopLevel) {
            lastTransitionKey = navBackStackEntry?.id
        }
        wasOnTopLevel = isTopLevel
    }
    val badges = remember(unreadInboxCount) {
        if (unreadInboxCount > 0) mapOf(RavenTopDestination.PROFILE to unreadInboxCount) else emptyMap()
    }

    RavenAdaptiveScaffold(
        currentDestination = activeTopDestination ?: lastTopDestination,
        onDestinationSelected = selectTopDestination,
        showNavigation = activeTopDestination != null,
        keepSideNavigation = true,
        immersive = isReader,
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
        Box(Modifier.fillMaxSize()) {
            content(lastTransitionKey)
            if (hostSnackbarState != null) {
                RavenHostSnackbarHost(hostSnackbarState, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
internal fun RavenRouteHost(
    navController: NavHostController,
    routeKey: String?,
    graph: NavGraphBuilder.() -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    RouteTransitionFrameRateHost(routeKey = routeKey) {
        NavHost(
            navController = navController,
            startDestination = RavenRoute.Home,
            enterTransition = { ravenPushEnterTransition(motionReduced) },
            exitTransition = { ravenPushExitTransition(motionReduced) },
            // NavHost puts the opaque parent below the fading page and handles gesture cancellation.
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ravenPopExitTransition(motionReduced) },
            predictivePopEnterTransition = { EnterTransition.None },
            predictivePopExitTransition = { ravenPopExitTransition(motionReduced) },
            sizeTransform = null,
            modifier = Modifier.fillMaxSize().background(LocalRavenColors.current.canvas),
            builder = graph,
        )
    }
}

/**
 * Votes peak refresh over the nav host for one route-transition window. Touch boost already covers
 * taps inside the app window, but 3-button-nav back, hardware keys, deep links and programmatic
 * navigation start push/pop transitions without it, and ARR panels would otherwise
 * render those large animations at the default (often 60Hz) category.
 */
@Composable
private fun RouteTransitionFrameRateHost(routeKey: Any?, content: @Composable () -> Unit) {
    val boosting = rememberRavenMotionBoost(trigger = routeKey)
    // RavenAdaptiveScaffold's root Surface already hosts a graphics layer on API 35+.
    Box(modifier = Modifier.fillMaxSize().ravenMotionFrameRate(active = boosting, withLayer = false)) {
        content()
    }
}
