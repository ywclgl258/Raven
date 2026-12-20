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
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenGlassBackdrop
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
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

/** Clearance applied to floating overlays (such as `AudioMiniBar`) above the compact glass capsule. */
internal val RAVEN_FLOATING_NAV_OVERLAY_CLEARANCE = 76.dp

fun isRavenRailWidth(widthDp: Int): Boolean = widthDp in RAVEN_RAIL_BREAKPOINT_DP until RAVEN_DRAWER_BREAKPOINT_DP

fun isRavenDrawerWidth(widthDp: Int): Boolean = widthDp >= RAVEN_DRAWER_BREAKPOINT_DP

/** Resolves the type of visible primary navigation for a window width in dp. */
fun resolveRavenNavigationSuiteType(
    showNavigation: Boolean,
    widthDp: Int,
): NavigationSuiteType = when {
    !showNavigation -> NavigationSuiteType.None
    isRavenDrawerWidth(widthDp) -> NavigationSuiteType.NavigationDrawer
    isRavenRailWidth(widthDp) -> NavigationSuiteType.NavigationRail
    else -> NavigationSuiteType.NavigationBar
}

/** Soft edge-to-edge feather size in dp. */
const val RAVEN_EDGE_FEATHER_HEIGHT_DP: Int = 14

fun shouldRenderEdgeToEdgeFeather(reduceTransparency: Boolean, enabled: Boolean = true): Boolean =
    enabled && !reduceTransparency

/** Adaptive primary navigation shell with a floating Immersive Light capsule bar, start rail, or drawer. */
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
    keepSideNavigation: Boolean = false,
    immersive: Boolean = false,
    railExtended: Boolean = false,
    onToggleRailExtended: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val adaptiveInfo = currentWindowAdaptiveInfoV2()
    val defaultType = NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(adaptiveInfo)
    val useSideNavigation = defaultType == NavigationSuiteType.NavigationRail
    val layoutType = if (useSideNavigation && isRavenDrawerWidth(adaptiveInfo.windowSizeClass.minWidthDp)) NavigationSuiteType.NavigationDrawer else defaultType
    val keyboardCoversBottomBar = !useSideNavigation && WindowInsets.isImeVisible
    val navigationVisible = !immersive && !keyboardCoversBottomBar && (showNavigation || (keepSideNavigation && useSideNavigation))
    val layoutBoost = rememberRavenMotionBoost(trigger = layoutType to navigationVisible)
    val navigationFraction = rememberNavigationVisibilityFraction(navigationVisible, motionReduced)
    val navigationHasAlpha by remember(navigationFraction) { derivedStateOf { navigationFraction() > 0f } }
    val renderNavigation = navigationVisible || navigationHasAlpha
    val backdropState = rememberRavenGlassBackdropState()
    val isFloatingRail = layoutType == NavigationSuiteType.NavigationRail
    val captureBackdrop = !reduceTransparency && renderNavigation && (layoutType == NavigationSuiteType.NavigationBar || isFloatingRail)
    val railAmbient = railAmbientAuraModifier(isFloatingRail && !reduceTransparency && !motionReduced, colors.crimson)
    Surface(
        modifier = modifier.ravenMotionFrameRate(active = layoutBoost).testTag("raven_adaptive_scaffold"),
        color = colors.canvas,
        contentColor = colors.inkPrimary,
    ) {
        Box(Modifier.fillMaxSize().then(if (isFloatingRail) Modifier.ravenSilkAmbientCanvas() else Modifier)) {
            RavenNavigationLayout(layoutType, navigationVisible, navigationFraction, navigation = {
                if (renderNavigation) {
                    Box(railAmbient) {
                        CompositionLocalProvider(LocalRavenGlassBackdrop provides if (captureBackdrop) backdropState else null) {
                            RavenAdaptiveNavigation(layoutType, navigationVisible, currentDestination, badges, onDestinationSelected, railExtended, onToggleRailExtended)
                        }
                    }
                }
            }) { navigationSpace ->
                val contentModifier = if (immersive) Modifier.captionBarPadding() else Modifier.ravenSafeWindowFrame(false).imePadding()
                val floatingBottomBarVisible = navigationVisible && layoutType == NavigationSuiteType.NavigationBar
                Box(Modifier.fillMaxSize().consumeWindowInsets(navigationSpace)) {
                    Box(Modifier.fillMaxSize().then(contentModifier)) {
                        RavenScaffoldContent(isIncognito, motionReduced, onExitIncognito, bottomOverlay, content, floatingBottomBarVisible, Modifier.ravenGlassBackdropSource(backdropState, captureBackdrop))
                    }
                    if (renderNavigation && layoutType == NavigationSuiteType.NavigationDrawer) {
                        Box(Modifier.matchParentSize().graphicsLayer { alpha = navigationFraction() }) { RavenAdaptiveEdgeChrome(layoutType) }
                    }
                }
            }
        }
    }
}

private fun railAmbientAuraModifier(enabled: Boolean, crimson: Color): Modifier {
    if (!enabled) return Modifier
    return Modifier.drawWithCache {
        val aura = Brush.radialGradient(
            colors = listOf(crimson.copy(alpha = 0.065f), Color.White.copy(alpha = 0.030f), Color.Transparent),
            center = Offset(44.dp.toPx(), size.height * 0.50f),
            radius = 220.dp.toPx(),
        )
        onDrawBehind { drawRect(aura) }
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
            Box(Modifier.fillMaxSize().then(backdropModifier).ravenSilkAmbientCanvas(forceForBackdropLayer = true)) { content() }
            if (floatingBottomBarVisible) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(44.dp)
                        .ravenScrollEdgeMask(RavenScrollEdge.Bottom, heightDp = 44f),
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
