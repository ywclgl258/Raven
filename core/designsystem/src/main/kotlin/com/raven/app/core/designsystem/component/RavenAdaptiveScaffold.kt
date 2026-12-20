package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.captionBarPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenGlassBackdrop
import com.raven.app.core.designsystem.theme.LocalRavenSharedGlassBackdrop
import com.raven.app.core.designsystem.theme.LocalRavenSilkCanvasProvided
import com.raven.app.core.designsystem.theme.RavenGlassBackdropState
import com.raven.app.core.designsystem.theme.RavenGlassGroup
import com.raven.app.core.designsystem.theme.RavenScrollEdge
import com.raven.app.core.designsystem.theme.ravenGlassBackdropSource
import com.raven.app.core.designsystem.theme.ravenScrollEdgeMask
import com.raven.app.core.designsystem.theme.ravenSilkAmbientCanvas
import com.raven.app.core.designsystem.theme.rememberRavenGlassBackdropState
import com.raven.app.core.model.RavenRoute

/** The 5 primary top-level navigation destinations in Raven. */
enum class RavenTopDestination(
    val label: String,
    val route: RavenRoute,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    HOME(
        label = "首页",
        route = RavenRoute.Home,
        selectedIcon = RavenIcons.Filled.Home,
        unselectedIcon = RavenIcons.Outlined.Home,
        testTag = "nav_home",
    ),
    EXPLORE(
        label = "发现",
        route = RavenRoute.Explore,
        selectedIcon = RavenIcons.Filled.Explore,
        unselectedIcon = RavenIcons.Outlined.Explore,
        testTag = "nav_explore",
    ),
    SEARCH(
        label = "搜索",
        route = RavenRoute.Search(),
        selectedIcon = RavenIcons.Filled.Search,
        unselectedIcon = RavenIcons.Outlined.Search,
        testTag = "nav_search",
    ),
    LIBRARY(
        label = "鸦巢",
        route = RavenRoute.Library,
        selectedIcon = RavenIcons.Filled.VideoLibrary,
        unselectedIcon = RavenIcons.Outlined.VideoLibrary,
        testTag = "nav_library",
    ),
    PROFILE(
        label = "我的",
        route = RavenRoute.Profile,
        selectedIcon = RavenIcons.Filled.Person,
        unselectedIcon = RavenIcons.Outlined.Person,
        testTag = "nav_profile",
    );

    fun matchesRoute(current: RavenRoute?): Boolean = when (this) {
        HOME -> current is RavenRoute.Home
        EXPLORE -> current is RavenRoute.Explore
        SEARCH -> current is RavenRoute.Search
        LIBRARY -> current is RavenRoute.Library
        PROFILE -> current is RavenRoute.Profile
    }
}

/** Breakpoint threshold in dp for a persistent start-side navigation rail. */
const val RAVEN_RAIL_BREAKPOINT_DP: Int = 600

/** Breakpoint threshold in dp for a permanent navigation drawer. */
const val RAVEN_DRAWER_BREAKPOINT_DP: Int = 1200

/** Clearance applied to floating overlays (such as `AudioMiniBar` and snackbars) above the centered floating dock. */
val RAVEN_FLOATING_NAV_OVERLAY_CLEARANCE: Dp = 84.dp

fun isRavenRailWidth(widthDp: Int): Boolean = widthDp in RAVEN_RAIL_BREAKPOINT_DP until RAVEN_DRAWER_BREAKPOINT_DP

fun isRavenDrawerWidth(widthDp: Int): Boolean = widthDp >= RAVEN_DRAWER_BREAKPOINT_DP

/** Resolves primary navigation topology: unified centered floating bottom dock across all window widths. */
fun resolveRavenNavigationSuiteType(
    showNavigation: Boolean,
    @Suppress("UNUSED_PARAMETER") widthDp: Int,
): NavigationSuiteType = if (showNavigation) NavigationSuiteType.NavigationBar else NavigationSuiteType.None

/** Soft edge-to-edge feather size in dp. */
const val RAVEN_EDGE_FEATHER_HEIGHT_DP: Int = 14

fun shouldRenderEdgeToEdgeFeather(reduceTransparency: Boolean, enabled: Boolean = true): Boolean =
    enabled && !reduceTransparency

/** Primary navigation shell with a unified centered floating bottom dock across phones, foldables, and tablets. */
@Composable
fun RavenAdaptiveScaffold(
    currentDestination: RavenTopDestination,
    onDestinationSelected: (RavenTopDestination) -> Unit,
    modifier: Modifier = Modifier,
    showNavigation: Boolean = true,
    badges: Map<RavenTopDestination, Int> = emptyMap(),
    isIncognito: Boolean = false,
    /** 固定在内容区底部。使用可消费的系统栏内边距，避开导航组件尚未占据的系统栏区域。 */
    bottomOverlay: (@Composable (applyNavigationBarsPadding: Boolean) -> Unit)? = null,
    onExitIncognito: (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") keepSideNavigation: Boolean = false,
    immersive: Boolean = false,
    @Suppress("UNUSED_PARAMETER") railExtended: Boolean = false,
    @Suppress("UNUSED_PARAMETER") onToggleRailExtended: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val layoutType = NavigationSuiteType.NavigationBar
    val keyboardCoversBottomBar = WindowInsets.isImeVisible
    val navigationVisible = !immersive && !keyboardCoversBottomBar && showNavigation
    val layoutBoost = rememberRavenMotionBoost(trigger = navigationVisible)
    val navigationFraction = rememberNavigationVisibilityFraction(navigationVisible, motionReduced)
    val navigationHasAlpha by remember(navigationFraction) { derivedStateOf { navigationFraction() > 0f } }
    val renderNavigation = navigationVisible || navigationHasAlpha
    val backdropState = rememberRavenGlassBackdropState()
    val captureBackdrop = false
    Surface(
        modifier = modifier.ravenMotionFrameRate(active = layoutBoost).testTag("raven_adaptive_scaffold"),
        color = colors.canvas,
        contentColor = colors.inkPrimary,
    ) {
        RavenGlassGroup {
            Box(Modifier.fillMaxSize()) {
                RavenNavigationLayout(layoutType, navigationVisible, navigationFraction, navigation = {
                    if (renderNavigation) {
                        CompositionLocalProvider(LocalRavenGlassBackdrop provides if (captureBackdrop) backdropState else null) {
                            RavenAdaptiveNavigation(layoutType, navigationVisible, currentDestination, badges, onDestinationSelected)
                        }
                    }
                }) { navigationSpace ->
                    val contentModifier = if (immersive) Modifier.captionBarPadding() else Modifier.ravenSafeWindowFrame(false).imePadding()
                    Box(Modifier.fillMaxSize().consumeWindowInsets(navigationSpace)) {
                        Box(Modifier.fillMaxSize().then(contentModifier)) {
                            RavenScaffoldContent(
                                isIncognito = isIncognito,
                                motionReduced = motionReduced,
                                onExitIncognito = onExitIncognito,
                                bottomOverlay = bottomOverlay,
                                content = content,
                                floatingBottomBarVisible = navigationVisible,
                                sharedBackdrop = if (captureBackdrop) backdropState else null,
                                backdropModifier = Modifier.ravenGlassBackdropSource(
                                    state = backdropState,
                                    enabled = captureBackdrop,
                                    skipWhenDelegated = true,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Protects side cutouts, side navigation bars, and desktop captions; screens own the status bar.
 */
@Composable
fun Modifier.ravenSafeWindowFrame(protectTopCutout: Boolean = true): Modifier {
    val cutout = if (protectTopCutout) {
        WindowInsets.displayCutout
    } else {
        WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    }
    return windowInsetsPadding(
        cutout.union(WindowInsets.captionBar)
            .union(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)),
    )
}

@Composable
private fun RavenScaffoldContent(
    isIncognito: Boolean,
    motionReduced: Boolean,
    onExitIncognito: (() -> Unit)?,
    bottomOverlay: (@Composable (Boolean) -> Unit)?,
    content: @Composable () -> Unit,
    floatingBottomBarVisible: Boolean = false,
    sharedBackdrop: RavenGlassBackdropState? = null,
    backdropModifier: Modifier = Modifier,
) {
    Column(Modifier.fillMaxSize()) {
        RavenIncognitoStrip(isIncognito, motionReduced, onExitIncognito)
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth().then(
                if (isIncognito) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier,
            ),
        ) {
            // Content flows full-bleed underneath the floating Immersive Light capsule bar; lists own
            // their bottom contentPadding so items scroll cleanly behind and past the glass chrome.
            Box(
                Modifier
                    .fillMaxSize()
                    .then(backdropModifier)
                    .ravenSilkAmbientCanvas(forceForBackdropLayer = true, skipWhenDelegatedTo = sharedBackdrop),
            ) {
                CompositionLocalProvider(
                    LocalRavenSharedGlassBackdrop provides sharedBackdrop,
                    LocalRavenSilkCanvasProvided provides true,
                ) {
                    content()
                }
            }
            if (floatingBottomBarVisible) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(84.dp)
                        .ravenScrollEdgeMask(RavenScrollEdge.Bottom, heightDp = 84f),
                )
            }
            if (bottomOverlay != null) {
                val overlayModifier = if (floatingBottomBarVisible) {
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = RAVEN_FLOATING_NAV_OVERLAY_CLEARANCE)
                } else {
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                }
                Box(overlayModifier) {
                    bottomOverlay(!floatingBottomBarVisible)
                }
            }
        }
    }
}
