package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateBounds
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.rememberRavenEmphasisTextStyle
import com.raven.app.core.designsystem.theme.rememberRavenInterpolatedTextStyle
import com.raven.app.core.designsystem.theme.rememberRavenWindowWidthDp
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor

/**
 * The 5 primary top-level navigation destinations in Raven.
 */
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
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
        testTag = "nav_home",
    ),
    EXPLORE(
        label = "发现",
        route = RavenRoute.Explore,
        selectedIcon = Icons.Filled.Explore,
        unselectedIcon = Icons.Outlined.Explore,
        testTag = "nav_explore",
    ),
    SEARCH(
        label = "搜索",
        route = RavenRoute.Search(),
        selectedIcon = Icons.Filled.Search,
        unselectedIcon = Icons.Outlined.Search,
        testTag = "nav_search",
    ),
    LIBRARY(
        label = "鸦巢",
        route = RavenRoute.Library(),
        selectedIcon = Icons.Filled.VideoLibrary,
        unselectedIcon = Icons.Outlined.VideoLibrary,
        testTag = "nav_library",
    ),
    PROFILE(
        label = "我的",
        route = RavenRoute.Profile,
        selectedIcon = Icons.Filled.Person,
        unselectedIcon = Icons.Outlined.Person,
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

/** Breakpoint threshold in dp at which Raven switches from bottom bar to persistent left NavigationRail. */
const val RAVEN_RAIL_BREAKPOINT_DP: Int = 600

/** Breakpoint threshold in dp at which Raven expands into a permanent NavigationDrawer. */
const val RAVEN_DRAWER_BREAKPOINT_DP: Int = 1200

/** Pure helper determining whether a window width should display the persistent left NavigationRail. */
fun isRavenRailWidth(widthDp: Int): Boolean = widthDp in RAVEN_RAIL_BREAKPOINT_DP until RAVEN_DRAWER_BREAKPOINT_DP

/** Pure helper determining whether a window width should display the expanded NavigationDrawer. */
fun isRavenDrawerWidth(widthDp: Int): Boolean = widthDp >= RAVEN_DRAWER_BREAKPOINT_DP

/** Pure helper resolving the adaptive [NavigationSuiteType] for a given window width in `dp`. */
fun resolveRavenNavigationSuiteType(
    showNavigation: Boolean,
    widthDp: Int,
): NavigationSuiteType = when {
    !showNavigation -> NavigationSuiteType.None
    isRavenDrawerWidth(widthDp) -> NavigationSuiteType.NavigationDrawer
    isRavenRailWidth(widthDp) -> NavigationSuiteType.NavigationRail
    else -> NavigationSuiteType.NavigationBar
}

/** Soft Edge-to-Edge feather height (`dp`) blending scrolling content into translucent system chrome. */
const val RAVEN_EDGE_FEATHER_HEIGHT_DP: Int = 14

/**
 * Pure helper determining whether translucent Edge-to-Edge soft edge feathers should be rendered.
 * Always disabled when [reduceTransparency] is active so opaque fallbacks stay razor-crisp.
 */
fun shouldRenderEdgeToEdgeFeather(
    reduceTransparency: Boolean,
    enabled: Boolean = true,
): Boolean = enabled && !reduceTransparency

/**
 * Adaptive primary navigation shell built on Material 3 `NavigationSuiteScaffold`.
 *
 * - `< 600dp`: Sleek OLED dark bottom bar (`Surface1`) with soft Edge-to-Edge bottom fade,
 *   crisp top [RavenColors.Hairline], and [RavenColors.Crimson] active indicator & icon tint.
 * - `600dp..1199dp`: Persistent left `NavigationRail` with vertical `Hairline`.
 * - `>= 1200dp`: Permanent `NavigationDrawer` with expanded labels.
 * - Uses [LookaheadScope] + [Modifier.animateBounds] with [LocalMotionReduced] instant fallback
 *   and LTPO high frame-rate voting for smooth foldable/freeform breakpoint transitions.
 * - Set [showNavigation] to `false` on full-screen sub-routes (e.g. Reader / GalleryDetail).
 */
@Composable
fun RavenAdaptiveScaffold(
    currentDestination: RavenTopDestination,
    onDestinationSelected: (RavenTopDestination) -> Unit,
    modifier: Modifier = Modifier,
    showNavigation: Boolean = true,
    badges: Map<RavenTopDestination, Int> = emptyMap(),
    isIncognito: Boolean = false,
    /** 常驻内容区底部的独立底槽（如音声迷你控制栏）；参数指示当前下方无系统底栏、需自行避让导航手势区。 */
    bottomOverlay: (@Composable (applyNavigationBarsPadding: Boolean) -> Unit)? = null,
    onExitIncognito: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val adaptiveInfo = currentWindowAdaptiveInfo(supportLargeAndXLargeWidth = true)
    val windowWidthDp = rememberRavenWindowWidthDp()
    val layoutType = resolveRavenNavigationSuiteType(
        showNavigation = showNavigation,
        widthDp = maxOf(adaptiveInfo.windowSizeClass.minWidthDp, windowWidthDp),
    )
    val boundsTransform = remember(motionReduced) { ravenAdaptiveBoundsTransform(motionReduced) }
    val layoutBoost = rememberRavenMotionBoost(trigger = layoutType)

    val navSurfaceColor = if (reduceTransparency) colors.surface1 else colors.floatingBarScrim
    val navItemColors = NavigationSuiteDefaults.itemColors(
        navigationBarItemColors = NavigationBarItemDefaults.colors(
            selectedIconColor = colors.crimson,
            selectedTextColor = colors.crimson,
            indicatorColor = colors.crimson.copy(alpha = 0.16f),
            unselectedIconColor = colors.inkSecondary,
            unselectedTextColor = colors.inkSecondary,
            disabledIconColor = colors.inkTertiary,
            disabledTextColor = colors.inkTertiary,
        ),
        navigationRailItemColors = NavigationRailItemDefaults.colors(
            selectedIconColor = colors.crimson,
            selectedTextColor = colors.crimson,
            indicatorColor = colors.crimson.copy(alpha = 0.16f),
            unselectedIconColor = colors.inkSecondary,
            unselectedTextColor = colors.inkSecondary,
            disabledIconColor = colors.inkTertiary,
            disabledTextColor = colors.inkTertiary,
        ),
        navigationDrawerItemColors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = colors.crimson.copy(alpha = 0.16f),
            unselectedContainerColor = Color.Transparent,
            selectedIconColor = colors.crimson,
            unselectedIconColor = colors.inkSecondary,
            selectedTextColor = colors.crimson,
            unselectedTextColor = colors.inkSecondary,
        ),
    )

    NavigationSuiteScaffold(
        modifier = modifier
            .ravenMotionFrameRate(active = layoutBoost)
            .testTag("raven_adaptive_scaffold"),
        layoutType = layoutType,
        containerColor = colors.canvas,
        contentColor = colors.inkPrimary,
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            navigationBarContainerColor = navSurfaceColor,
            navigationBarContentColor = colors.inkPrimary,
            navigationRailContainerColor = navSurfaceColor,
            navigationRailContentColor = colors.inkPrimary,
            navigationDrawerContainerColor = navSurfaceColor,
            navigationDrawerContentColor = colors.inkPrimary,
        ),
        navigationSuiteItems = {
            RavenTopDestination.entries.forEach { destination ->
                val selected = destination == currentDestination
                val badgeCount = badges[destination] ?: 0
                item(
                    selected = selected,
                    onClick = {
                        if (!selected) {
                            feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                        }
                        onDestinationSelected(destination)
                    },
                    modifier = Modifier.testTag(destination.testTag),
                    icon = {
                        RavenNavDestinationIcon(
                            destination = destination,
                            selected = selected,
                        )
                    },
                    label = {
                        RavenNavDestinationLabel(
                            label = destination.label,
                            selected = selected,
                        )
                    },
                    badge = if (badgeCount > 0) {
                        {
                            RavenPopBadge(
                                count = badgeCount,
                                containerColor = colors.crimsonFill,
                                contentColor = colors.inkPrimary,
                            )
                        }
                    } else {
                        null
                    },
                    colors = navItemColors,
                )
            }
        },
    ) {
        LookaheadScope {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    RavenIncognitoStrip(
                        visible = isIncognito,
                        motionReduced = motionReduced,
                        onExitIncognito = onExitIncognito,
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .animateBounds(
                                lookaheadScope = this@LookaheadScope,
                                boundsTransform = boundsTransform,
                            )
                            .then(
                                if (isIncognito) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier,
                            ),
                    ) {
                        content()
                    }
                    if (bottomOverlay != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateBounds(
                                    lookaheadScope = this@LookaheadScope,
                                    boundsTransform = boundsTransform,
                                ),
                        ) {
                            bottomOverlay(layoutType != NavigationSuiteType.NavigationBar)
                        }
                    }
                }
                RavenAdaptiveEdgeChrome(
                    layoutType = layoutType,
                    reduceTransparency = reduceTransparency,
                )
            }
        }
    }
}

@Composable
private fun RavenIncognitoStrip(
    visible: Boolean,
    motionReduced: Boolean,
    onExitIncognito: (() -> Unit)?,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    AnimatedVisibility(
        visible = visible,
        enter = if (motionReduced) {
            fadeIn(snap())
        } else {
            expandVertically(
                animationSpec = tween(
                    durationMillis = 200,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = 180,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
        },
        exit = if (motionReduced) {
            fadeOut(snap())
        } else {
            shrinkVertically(
                animationSpec = tween(
                    durationMillis = 180,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            ) + fadeOut(
                animationSpec = tween(
                    durationMillis = 140,
                    easing = RavenMotion.HarmonyDecelerationEasing,
                ),
            )
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface2)
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 5.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("raven_incognito_strip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(colors.crimson),
                )
                Text(
                    text = "无痕模式已开启 · 暂停保存历史、搜索与浏览进度",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onExitIncognito != null) {
                    val exitInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .ravenSpringPress(interactionSource = exitInteraction)
                            .clip(RavenShapes.PillShape)
                            .background(colors.surface3)
                            .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                            .clickable(
                                interactionSource = exitInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = {
                                    feedback.perform(RavenFeedbackEffect.TAP)
                                    onExitIncognito()
                                },
                            )
                            .semantics { contentDescription = "退出无痕模式" }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("raven_incognito_exit"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "退出",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        }
    }
}

@Composable
private fun BoxScope.RavenAdaptiveEdgeChrome(
    layoutType: NavigationSuiteType,
    reduceTransparency: Boolean,
) {
    val colors = LocalRavenColors.current
    val showFeather = shouldRenderEdgeToEdgeFeather(reduceTransparency = reduceTransparency)
    val horizontalSpecularHairline = remember(colors.hairline, colors.lightRimTop) {
        Brush.horizontalGradient(
            colors = listOf(colors.hairline, colors.lightRimTop, colors.hairline),
        )
    }
    val verticalSpecularHairline = remember(colors.hairline, colors.lightRimTop) {
        Brush.verticalGradient(
            colors = listOf(colors.hairline, colors.lightRimTop, colors.hairline),
        )
    }
    val bottomEdgeFeather = remember(colors.canvas) {
        Brush.verticalGradient(
            colors = listOf(Color.Transparent, colors.canvas.copy(alpha = 0.52f)),
        )
    }
    val startEdgeFeather = remember(colors.canvas) {
        Brush.horizontalGradient(
            colors = listOf(colors.canvas.copy(alpha = 0.36f), Color.Transparent),
        )
    }

    when (layoutType) {
        NavigationSuiteType.NavigationBar -> {
            if (showFeather) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(RAVEN_EDGE_FEATHER_HEIGHT_DP.dp)
                        .background(bottomEdgeFeather),
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(horizontalSpecularHairline),
            )
        }
        NavigationSuiteType.NavigationRail,
        NavigationSuiteType.NavigationDrawer,
        -> {
            if (showFeather) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        .width(10.dp)
                        .background(startEdgeFeather),
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(0.5.dp)
                    .background(verticalSpecularHairline),
            )
        }
        else -> Unit
    }
}

@Composable
private fun RavenNavDestinationLabel(
    label: String,
    selected: Boolean,
) {
    val motionReduced = LocalMotionReduced.current
    val emphasisState = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyStandardEasing,
            )
        },
        label = "ravenNavLabelEmphasis",
    )
    val labelStyle = rememberRavenEmphasisTextStyle(
        baseStyle = MaterialTheme.typography.labelSmall,
        emphasisProvider = { emphasisState.value },
        restWeight = FontWeight.Medium,
        emphasizedWeight = FontWeight.SemiBold,
    )
    Text(
        text = label,
        style = labelStyle,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RavenNavDestinationIcon(
    destination: RavenTopDestination,
    selected: Boolean,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val scaleBoost = rememberRavenMotionBoost(trigger = selected, durationMillis = 360L)
    val iconScaleState = animateFloatAsState(
        targetValue = if (selected) 1.08f else 1.0f,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            RavenMotion.interactiveSpringSpec()
        },
        label = "ravenNavIconScale",
    )
    val glyph = when (destination) {
        RavenTopDestination.HOME -> if (selected) RavenMorphIcons.HomeActive else RavenMorphIcons.HomeOutline
        RavenTopDestination.EXPLORE -> if (selected) RavenMorphIcons.ExploreActive else RavenMorphIcons.ExploreOutline
        RavenTopDestination.SEARCH -> if (selected) RavenMorphIcons.SearchActive else RavenMorphIcons.SearchOutline
        RavenTopDestination.LIBRARY -> if (selected) RavenMorphIcons.LibraryActive else RavenMorphIcons.LibraryOutline
        RavenTopDestination.PROFILE -> if (selected) RavenMorphIcons.ProfileActive else RavenMorphIcons.ProfileOutline
    }
    Box(
        modifier = Modifier
            .ravenBurstFeedback(trigger = selected, burstColor = colors.crimson)
            .ravenSquashPress(),
        contentAlignment = Alignment.Center,
    ) {
        RavenMorphIcon(
            glyph = glyph,
            size = 24.dp,
            strokeWidth = 2.dp,
            springPreset = MorphSpringPreset.SNAPPY,
            contentDescription = null,
            modifier = Modifier
                .ravenMotionFrameRate(active = scaleBoost, withLayer = false)
                .graphicsLayer {
                    val s = iconScaleState.value
                    scaleX = s
                    scaleY = s
                },
        )
    }
}

/**
 * Refined OLED / frosted top app bar with Apple HIG spacing, Edge-to-Edge soft status-bar and
 * bottom edge transitions, optical variable-font title morphing (`collapseFraction`), 200% font
 * scale resilience, and specular bottom hairline separator.
 */
@Composable
fun RavenTopBar(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    frosted: Boolean = false,
    showBottomHairline: Boolean = true,
    applyStatusBarsPadding: Boolean = true,
    navigationIcon: (@Composable () -> Unit)? = null,
    titleContent: (@Composable () -> Unit)? = null,
    collapseFraction: Float = 0f,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val showFeather = shouldRenderEdgeToEdgeFeather(reduceTransparency = reduceTransparency, enabled = frosted)
    val clampedCollapse = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    val baseTitleStyle = MaterialTheme.typography.titleLarge
    val collapsedTitleStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    val resolvedTitleStyle = rememberRavenInterpolatedTextStyle(
        restStyle = baseTitleStyle,
        emphasizedStyle = collapsedTitleStyle,
        fraction = clampedCollapse,
        restWidth = 100f,
        emphasizedWidth = 98f,
    )
    val topStatusScrim = remember(colors.canvas) {
        Brush.verticalGradient(
            colors = listOf(colors.canvas.copy(alpha = 0.44f), Color.Transparent),
        )
    }

    val barBody: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (showFeather && applyStatusBarsPadding) {
                Box(modifier = Modifier.matchParentSize().background(topStatusScrim))
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (navigationIcon != null) {
                        navigationIcon()
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        when {
                            titleContent != null -> titleContent()
                            !title.isNullOrBlank() -> {
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = title,
                                        style = resolvedTitleStyle,
                                        color = colors.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.semantics { heading() },
                                    )
                                    if (!subtitle.isNullOrBlank()) {
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.bodySmall.tabular(),
                                            color = colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        content = actions,
                    )
                }
                RavenTopBarBottomEdge(
                    showBottomHairline = showBottomHairline,
                    showFeather = showFeather,
                )
            }
        }
    }

    if (frosted) {
        RavenFrostedBox(
            modifier = modifier.fillMaxWidth(),
            shape = RectangleShape,
            reduceTransparency = reduceTransparency,
            borderWidth = 0.dp,
            borderColor = Color.Transparent,
            tier = RavenMaterialTier.THIN,
        ) {
            barBody()
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .background(colors.canvas),
        ) {
            barBody()
        }
    }
}

@Composable
private fun RavenTopBarBottomEdge(
    showBottomHairline: Boolean,
    showFeather: Boolean,
) {
    val colors = LocalRavenColors.current
    val bottomSpecularHairline = remember(colors.hairline, colors.lightRimTop) {
        Brush.horizontalGradient(
            colors = listOf(colors.hairline, colors.lightRimTop, colors.hairline),
        )
    }
    val bottomSoftFeather = remember(colors.canvas) {
        Brush.verticalGradient(
            colors = listOf(colors.canvas.copy(alpha = 0.24f), Color.Transparent),
        )
    }
    when {
        showBottomHairline && showFeather -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(bottomSpecularHairline),
            )
        }
        showBottomHairline -> {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = colors.hairline,
            )
        }
        showFeather -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .background(bottomSoftFeather),
            )
        }
    }
}

/**
 * Compact site-switcher pill displaying a subtle [MediaKind] indicator, the active site's
 * [SiteDescriptor.shortName], and a dropdown chevron inside a guaranteed `>= 48dp` touch target.
 */
@Composable
fun RavenSiteSwitcherPill(
    site: SiteDescriptor,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    frosted: Boolean = false,
) {
    RavenSiteSwitcherPill(
        shortName = site.shortName,
        mediaKind = site.primaryKind,
        onClick = onClick,
        modifier = modifier,
        frosted = frosted,
    )
}

/**
 * String-based overload of [RavenSiteSwitcherPill] for lightweight states or previews.
 */
@Composable
fun RavenSiteSwitcherPill(
    shortName: String,
    mediaKind: MediaKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    frosted: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val kindGlyph = when (mediaKind) {
        MediaKind.VIDEO -> RavenMorphIcons.Movie
        MediaKind.COMIC, MediaKind.SERIAL_COMIC -> RavenMorphIcons.Book
        MediaKind.PHOTO -> RavenMorphIcons.Photo
        MediaKind.AUDIO -> RavenMorphIcons.VolumeOn
    }
    val kindDotColor by animateColorAsState(
        targetValue = when (mediaKind) {
            MediaKind.VIDEO -> colors.crimson
            MediaKind.COMIC, MediaKind.SERIAL_COMIC -> colors.inkPrimary
            MediaKind.PHOTO -> colors.inkSecondary
            MediaKind.AUDIO -> colors.crimson
        },
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
        },
        label = "ravenSiteSwitcherKindDotColor",
    )
    val kindLabel = when (mediaKind) {
        MediaKind.VIDEO -> "视频站点"
        MediaKind.COMIC -> "漫画站点"
        MediaKind.SERIAL_COMIC -> "连载漫画站点"
        MediaKind.PHOTO -> "写真站点"
        MediaKind.AUDIO -> "音声站点"
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .ravenSquashPress(interactionSource = interactionSource)
            .semantics { contentDescription = "切换站点：$shortName（$kindLabel）" }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onClick()
                },
            )
            .testTag("raven_site_switcher_pill"),
        contentAlignment = Alignment.CenterStart,
    ) {
        val pillContent: @Composable () -> Unit = {
            Row(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clearAndSetSemantics {}
                    .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(kindDotColor),
                )
                RavenMorphIcon(
                    glyph = kindGlyph,
                    tint = colors.inkSecondary,
                    size = 15.dp,
                    strokeWidth = 1.5.dp,
                    springPreset = MorphSpringPreset.SNAPPY,
                )
                Text(
                    text = shortName,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                RavenMorphIcon(
                    glyph = RavenMorphIcons.ChevronDown,
                    tint = colors.inkSecondary,
                    size = 18.dp,
                )
            }
        }

        if (frosted) {
            RavenFrostedBox(
                shape = RavenShapes.PillShape,
                reduceTransparency = reduceTransparency,
                borderColor = colors.lightRimTop,
                tier = RavenMaterialTier.ULTRA_THIN,
            ) {
                Box(
                    modifier = Modifier.ravenInteractiveLight(
                        interactionSource = interactionSource,
                        shape = RavenShapes.PillShape,
                        glowColor = colors.interactiveGlow,
                    ),
                ) {
                    pillContent()
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.surface2)
                    .ravenInteractiveLight(
                        interactionSource = interactionSource,
                        shape = RavenShapes.PillShape,
                        glowColor = colors.interactiveGlow,
                    )
                    .border(width = 0.5.dp, color = colors.hairline, shape = RavenShapes.PillShape),
            ) {
                pillContent()
            }
        }
    }
}

/**
 * Minimalist Raven wordmark with signature Raven Crimson dot accent.
 */
@Composable
fun RavenBrandWordmark(
    modifier: Modifier = Modifier,
    title: String = "RAVEN",
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.5).sp,
            ),
            color = colors.inkPrimary,
            maxLines = 1,
        )
        RavenLivingBrandDot(
            size = 5.dp,
            color = colors.crimson,
            modifier = Modifier.padding(bottom = 5.dp),
        )
    }
}
