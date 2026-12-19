package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuite
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItemColors
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.ravenFrostedBackdropLayer
import com.raven.app.core.designsystem.theme.rememberRavenVariableFontFamily
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize

@Composable
internal fun RavenAdaptiveNavigation(
    layoutType: NavigationSuiteType,
    interactive: Boolean,
    currentDestination: RavenTopDestination,
    badges: Map<RavenTopDestination, Int>,
    onDestinationSelected: (RavenTopDestination) -> Unit,
    railExtended: Boolean = false,
    onToggleRailExtended: (() -> Unit)? = null,
) {
    val reduceTransparency = LocalReduceTransparency.current
    val windowSize = rememberRavenWindowSize()
    val navigationSafety = if (layoutType == NavigationSuiteType.NavigationBar) {
        WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    } else {
        WindowInsets.displayCutout
            .union(WindowInsets.captionBar)
            .union(WindowInsets.statusBars)
            .union(WindowInsets.navigationBars)
            .only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)
    }
    val containerModifier = Modifier
        .ravenFrostedBackdropLayer(reduceTransparency, RectangleShape, tier = RavenMaterialTier.REGULAR)
        .windowInsetsPadding(navigationSafety)
    val floatingRailSafety = Modifier.windowInsetsPadding(navigationSafety)

    when {
        layoutType == NavigationSuiteType.NavigationBar -> RavenFloatingNavigationBar(
            interactive = interactive,
            currentDestination = currentDestination,
            badges = badges,
            onDestinationSelected = onDestinationSelected,
            modifier = Modifier.windowInsetsPadding(navigationSafety),
        )
        isCompactShortNavigationRail(layoutType, windowSize.heightDp) -> RavenShortNavigationRail(
            interactive, currentDestination, badges, onDestinationSelected, containerModifier,
        )
        isExtendedNavigationRailEligible(layoutType, windowSize.widthDp, windowSize.heightDp) &&
            (railExtended || onToggleRailExtended != null) -> RavenFloatingGlassRailHost(floatingRailSafety) {
            RavenExtendedNavigationRail(
                interactive, currentDestination, badges, onDestinationSelected, railExtended,
                onToggleRailExtended, Modifier,
            )
        }
        layoutType == NavigationSuiteType.NavigationRail -> RavenFloatingGlassRailHost(floatingRailSafety) {
            RavenExtendedNavigationRail(
                interactive, currentDestination, badges, onDestinationSelected,
                railExtended = false, onToggleRailExtended = null, modifier = Modifier,
            )
        }
        else -> RavenStandardNavigationSuite(
            layoutType, interactive, currentDestination, badges, onDestinationSelected, containerModifier,
        )
    }
}

@Composable
private fun RavenFloatingGlassRailHost(
    safetyModifier: Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    Box(
        modifier = safetyModifier.fillMaxHeight().padding(start = 12.dp, end = 6.dp, top = 16.dp, bottom = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        RavenGlassSurface(
            variant = RavenGlassVariant.Regular,
            tier = RavenMaterialTier.REGULAR,
            shape = FloatingNavCapsuleShape,
            borderColor = if (reduceTransparency) colors.outlineSubtle else colors.lightRimTop,
            borderWidth = 0.55.dp,
            refractionCornerRadius = 32.dp,
        ) {
            content()
        }
    }
}

@Composable
private fun RavenStandardNavigationSuite(
    layoutType: NavigationSuiteType,
    interactive: Boolean,
    currentDestination: RavenTopDestination,
    badges: Map<RavenTopDestination, Int>,
    onDestinationSelected: (RavenTopDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val reduceTransparency = LocalReduceTransparency.current
    val itemColors = ravenNavigationItemColors(colors, reduceTransparency)
    NavigationSuite(
        modifier = modifier,
        layoutType = layoutType,
        colors = NavigationSuiteDefaults.colors(
            navigationBarContainerColor = Color.Transparent,
            navigationBarContentColor = colors.inkPrimary,
            navigationRailContainerColor = Color.Transparent,
            navigationRailContentColor = colors.inkPrimary,
            navigationDrawerContainerColor = Color.Transparent,
            navigationDrawerContentColor = colors.inkPrimary,
        ),
    ) {
        val indicatorBorder = resolveNavActiveIndicatorBorderColor(colors, reduceTransparency)
        RavenTopDestination.entries.forEach { destination ->
            val selected = destination == currentDestination
            val badgeCount = badges[destination] ?: 0
            item(
                selected = selected,
                onClick = {
                    if (interactive) {
                        if (!selected) feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                        onDestinationSelected(destination)
                    }
                },
                modifier = Modifier.ravenNavItemModifier(destination, selected, interactive, layoutType, indicatorBorder),
                icon = { RavenNavDestinationIcon(destination, selected, layoutType, indicatorBorder) },
                label = { RavenNavDestinationLabel(destination.label, selected) },
                badge = if (badgeCount > 0) {
                    { RavenPopBadge(count = badgeCount, containerColor = colors.crimsonFill, contentColor = colors.onCrimsonFill) }
                } else {
                    null
                },
                colors = itemColors,
            )
        }
    }
}

@Composable
private fun ravenNavigationItemColors(
    colors: RavenExtendedColors,
    reduceTransparency: Boolean,
): NavigationSuiteItemColors {
    // Apple Liquid Glass active droplet: luminous crystalline glass pill instead of muddy dark red.
    val activeIndicator = if (reduceTransparency) colors.surface3 else Color.White.copy(alpha = 0.14f)
    val selectedIcon = if (reduceTransparency) colors.inkPrimary else colors.crimson
    return NavigationSuiteDefaults.itemColors(
        navigationBarItemColors = NavigationBarItemDefaults.colors(
            selectedIconColor = selectedIcon,
            selectedTextColor = colors.inkPrimary,
            indicatorColor = activeIndicator,
            unselectedIconColor = colors.inkSecondary,
            unselectedTextColor = colors.inkSecondary,
            disabledIconColor = colors.inkTertiary,
            disabledTextColor = colors.inkTertiary,
        ),
        navigationRailItemColors = ravenRailItemColors(colors, reduceTransparency),
        navigationDrawerItemColors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = activeIndicator,
            unselectedContainerColor = Color.Transparent,
            selectedIconColor = selectedIcon,
            unselectedIconColor = colors.inkSecondary,
            selectedTextColor = colors.inkPrimary,
            unselectedTextColor = colors.inkSecondary,
        ),
    )
}

@Composable
internal fun RavenNavDestinationLabel(label: String, selected: Boolean) {
    val base = MaterialTheme.typography.labelSmall
    val family = rememberRavenVariableFontFamily(
        weight = if (selected) 625 else 500,
        opticalSizeSp = if (base.fontSize.isSp) base.fontSize.value else 11f,
    )
    val style = remember(base, family, selected) {
        base.copy(
            fontFamily = family,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
    Text(
        text = label,
        style = style,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

internal fun resolveNavActiveIndicatorBorderColor(
    colors: RavenExtendedColors,
    reduceTransparency: Boolean,
): Color = if (reduceTransparency) colors.crimson.copy(alpha = 0.45f) else Color.Transparent

internal fun Modifier.ravenNavItemModifier(
    destination: RavenTopDestination,
    selected: Boolean,
    interactive: Boolean,
    layoutType: NavigationSuiteType,
    indicatorBorder: Color,
): Modifier {
    val base = testTag(destination.testTag).then(
        if (selected && layoutType == NavigationSuiteType.NavigationDrawer && indicatorBorder != Color.Transparent) {
            Modifier.border(1.dp, indicatorBorder, CircleShape)
        } else {
            Modifier
        },
    )
    return if (interactive) base else base.focusProperties { canFocus = false }.semantics { hideFromAccessibility() }
}

@Composable
internal fun RavenNavDestinationIcon(
    destination: RavenTopDestination,
    selected: Boolean,
    @Suppress("UNUSED_PARAMETER") layoutType: NavigationSuiteType,
    @Suppress("UNUSED_PARAMETER") indicatorBorderColor: Color,
) {
    val motionReduced = LocalMotionReduced.current
    val (outline, active) = navigationGlyphs.getValue(destination)
    val activePop by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (motionReduced) snap() else spring(dampingRatio = 0.58f, stiffness = 520f),
        label = "ravenNavIconPop",
    )
    RavenMorphIcon(
        glyph = if (selected) active else outline,
        size = 22.dp,
        strokeWidth = 1.9.dp,
        springPreset = MorphSpringPreset.SNAPPY,
        contentDescription = null,
        modifier = Modifier.graphicsLayer {
            if (!motionReduced) {
                val s = 1f + 0.08f * activePop
                scaleX = s
                scaleY = s
                translationY = -0.8.dp.toPx() * activePop
            }
        },
    )
}

private val navigationGlyphs = mapOf(
    RavenTopDestination.HOME to (RavenMorphIcons.HomeOutline to RavenMorphIcons.HomeActive),
    RavenTopDestination.EXPLORE to (RavenMorphIcons.ExploreOutline to RavenMorphIcons.ExploreActive),
    RavenTopDestination.SEARCH to (RavenMorphIcons.SearchOutline to RavenMorphIcons.SearchActive),
    RavenTopDestination.LIBRARY to (RavenMorphIcons.LibraryOutline to RavenMorphIcons.LibraryActive),
    RavenTopDestination.PROFILE to (RavenMorphIcons.ProfileOutline to RavenMorphIcons.ProfileActive),
)
