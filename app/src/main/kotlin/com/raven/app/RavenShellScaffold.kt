package com.raven.app

import androidx.compose.animation.EnterTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import com.raven.app.core.designsystem.component.LocalRavenSnackbarBottomClearance
import com.raven.app.core.designsystem.component.RAVEN_FLOATING_NAV_OVERLAY_CLEARANCE
import com.raven.app.core.designsystem.component.RavenAdaptiveScaffold
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute

internal fun shouldShowIncognitoStrip(isIncognito: Boolean, immersive: Boolean): Boolean =
    isIncognito && !immersive

internal fun shouldShowAudioMiniBar(
    immersive: Boolean,
    isAudioWork: Boolean,
    imeVisible: Boolean = false,
): Boolean = !immersive && !isAudioWork && !imeVisible

@OptIn(ExperimentalLayoutApi::class)

@Composable
internal fun RavenShellScaffold(
    navController: NavHostController,
    selectTopDestination: (RavenTopDestination) -> Unit,
    unreadInboxCount: Int,
    isIncognito: Boolean,
    onExitIncognito: (() -> Unit)?,
    hostSnackbarState: SnackbarHostState?,
    modifier: Modifier = Modifier,
    lastTopDestinationState: MutableState<RavenTopDestination> = rememberSaveable(
        saver = enumStateSaver(RavenTopDestination.entries),
    ) { mutableStateOf(RavenTopDestination.HOME) },
    railExtended: Boolean = false,
    onToggleRailExtended: (() -> Unit)? = null,
    content: @Composable (String?) -> Unit,
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isReader = currentDestination?.hasRoute<RavenRoute.Reader>() == true ||
        currentDestination?.hasRoute<RavenRoute.NovelReader>() == true
    val activeTopDestination: RavenTopDestination? =
        if (navBackStackEntry == null) RavenTopDestination.HOME else navBackStackEntry?.resolveTopLevelDestination()

    var lastTopDestination by lastTopDestinationState
    val imeVisible = WindowInsets.isImeVisible
    val lastTransitionKey = rememberShellTransitionKey(activeTopDestination, navBackStackEntry?.id, imeVisible) {
        lastTopDestination = it
    }
    val (displayedTopDestination, onDockDestinationSelected) = rememberOptimisticDockSelection(
        activeTopDestination = activeTopDestination,
        lastTopDestination = lastTopDestination,
        selectTopDestination = selectTopDestination,
    )
    val badges = remember(unreadInboxCount) {
        if (unreadInboxCount > 0) mapOf(RavenTopDestination.PROFILE to unreadInboxCount) else emptyMap()
    }
    val showIncognito = shouldShowIncognitoStrip(isIncognito = isIncognito, immersive = isReader)
    val showAudioMiniBar = shouldShowAudioMiniBar(
        immersive = isReader,
        isAudioWork = currentDestination?.hasRoute<RavenRoute.AudioWork>() == true,
        imeVisible = imeVisible,
    )

    val miniBarHeight = remember { mutableIntStateOf(0) }
    val dockVisible = activeTopDestination != null && !isReader && !imeVisible
    RavenAdaptiveScaffold(
        currentDestination = displayedTopDestination,
        onDestinationSelected = onDockDestinationSelected,
        showNavigation = activeTopDestination != null,
        immersive = isReader,
        badges = badges,
        isIncognito = showIncognito,
        onExitIncognito = if (showIncognito) onExitIncognito else null,
        railExtended = railExtended,
        onToggleRailExtended = onToggleRailExtended,
        // 音声后台播放时的左下角悬浮播放球；音声详情页与沉浸式阅读器隐藏。
        bottomOverlay = { applyNavigationBarsPadding ->
            AudioMiniBar(
                visible = showAudioMiniBar,
                modifier = (if (applyNavigationBarsPadding) Modifier.navigationBarsPadding() else Modifier)
                    .onSizeChanged { miniBarHeight.intValue = it.height },
                onOpen = { route -> navController.navigate(route) { launchSingleTop = true } },
            )
        },
        modifier = modifier.fillMaxSize(),
    ) {
        RavenShellContent(
            content = content,
            transitionKey = lastTransitionKey,
            snackbarState = hostSnackbarState,
            miniBarHeightPx = miniBarHeight.intValue,
            dockVisible = dockVisible,
        )
    }
}

private const val DOCK_GLIDE_HEAD_START_NANOS: Long = 115_000_000L
private const val DOCK_GLIDE_MAX_FRAMES: Int = 15

@Composable
private fun rememberOptimisticDockSelection(
    activeTopDestination: RavenTopDestination?,
    lastTopDestination: RavenTopDestination,
    selectTopDestination: (RavenTopDestination) -> Unit,
): Pair<RavenTopDestination, (RavenTopDestination) -> Unit> {
    val motionReduced = LocalMotionReduced.current
    var pendingTopDestination by remember { mutableStateOf<RavenTopDestination?>(null) }
    val latestSelectTop by rememberUpdatedState(selectTopDestination)
    LaunchedEffect(pendingTopDestination) {
        val target = pendingTopDestination ?: return@LaunchedEffect
        val startNanos = withFrameNanos { it }
        var frames = 0
        while (frames < DOCK_GLIDE_MAX_FRAMES) {
            val nowNanos = withFrameNanos { it }
            frames++
            if (nowNanos - startNanos >= DOCK_GLIDE_HEAD_START_NANOS) break
        }
        try {
            latestSelectTop(target)
        } finally {
            if (pendingTopDestination == target) pendingTopDestination = null
        }
    }
    val displayed = pendingTopDestination ?: activeTopDestination ?: lastTopDestination
    val onSelect: (RavenTopDestination) -> Unit = remember(
        motionReduced,
        activeTopDestination,
        lastTopDestination,
        selectTopDestination,
    ) {
        { target ->
            val isDirectSwitch = !motionReduced &&
                target != (pendingTopDestination ?: activeTopDestination) &&
                !(activeTopDestination == null && lastTopDestination == target)
            if (isDirectSwitch) {
                pendingTopDestination = target
            } else {
                pendingTopDestination = null
                selectTopDestination(target)
            }
        }
    }
    return displayed to onSelect
}

@Composable
private fun rememberShellTransitionKey(
    activeTopDestination: RavenTopDestination?,
    entryId: String?,
    imeVisible: Boolean,
    onTopLevel: (RavenTopDestination) -> Unit,
): String? {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val latestImeVisible by rememberUpdatedState(imeVisible)
    var lastTransitionKey by remember { mutableStateOf<String?>(null) }
    var wasOnTopLevel by remember { mutableStateOf(true) }
    var previousEntryId by remember { mutableStateOf(entryId) }
    LaunchedEffect(activeTopDestination, entryId) {
        if (entryId != previousEntryId) {
            previousEntryId = entryId
            if (latestImeVisible) {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            }
        }
        val isTopLevel = activeTopDestination != null
        if (activeTopDestination != null) onTopLevel(activeTopDestination)
        // Only boost refresh rate on push/pop route fades involving non-top-level destinations.
        if (!isTopLevel || !wasOnTopLevel) lastTransitionKey = entryId
        wasOnTopLevel = isTopLevel
    }
    return lastTransitionKey
}

@Composable
private fun RavenShellContent(
    content: @Composable (String?) -> Unit,
    transitionKey: String?,
    snackbarState: SnackbarHostState?,
    miniBarHeightPx: Int,
    dockVisible: Boolean,
) {
    val miniBarClearance = with(LocalDensity.current) { miniBarHeightPx.toDp() }
    val snackbarBottomClearance = miniBarClearance + if (dockVisible) RAVEN_FLOATING_NAV_OVERLAY_CLEARANCE else 0.dp
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalRavenSnackbarBottomClearance provides snackbarBottomClearance) {
            content(transitionKey)
        }
        if (snackbarState != null) {
            // Keep host snackbars above both the centered floating dock and the audio orb.
            RavenSnackbarHost(
                snackbarState,
                Modifier.align(Alignment.BottomCenter),
                bottomClearance = snackbarBottomClearance,
            )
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
