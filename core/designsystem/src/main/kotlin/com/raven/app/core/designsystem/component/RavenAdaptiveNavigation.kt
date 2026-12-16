package com.raven.app.core.designsystem.component

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.ravenFrostedBackdropLayer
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
        WindowInsets.displayCutout.union(WindowInsets.captionBar)
            .only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)
    }
    val containerModifier = Modifier
        .ravenFrostedBackdropLayer(reduceTransparency, RectangleShape, tier = RavenMaterialTier.REGULAR)
        .windowInsetsPadding(navigationSafety)

    when {
        isCompactShortNavigationRail(layoutType, windowSize.heightDp) -> RavenShortNavigationRail(
            interactive, currentDestination, badges, onDestinationSelected, containerModifier,
        )
        isExtendedNavigationRailEligible(layoutType, windowSize.widthDp, windowSize.heightDp) &&
            (railExtended || onToggleRailExtended != null) -> RavenExtendedNavigationRail(
            interactive, currentDestination, badges, onDestinationSelected, railExtended,
            onToggleRailExtended, containerModifier,
        )
        else -> RavenStandardNavigationSuite(
            layoutType, interactive, currentDestination, badges, onDestinationSelected, containerModifier,
        )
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
    val activeIndicator = if (reduceTransparency) colors.surface3 else colors.crimson.copy(alpha = 0.18f)
    return NavigationSuiteDefaults.itemColors(
        navigationBarItemColors = NavigationBarItemDefaults.colors(
            selectedIconColor = colors.inkPrimary,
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
            selectedIconColor = colors.inkPrimary,
            unselectedIconColor = colors.inkSecondary,
            selectedTextColor = colors.inkPrimary,
            unselectedTextColor = colors.inkSecondary,
        ),
    )
}

@Composable
internal fun RavenNavDestinationLabel(label: String, selected: Boolean) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        ),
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
        } else Modifier,
    )
    return if (interactive) base else base.focusProperties { canFocus = false }.semantics { hideFromAccessibility() }
}

@Composable
internal fun RavenNavDestinationIcon(
    destination: RavenTopDestination,
    selected: Boolean,
    layoutType: NavigationSuiteType,
    indicatorBorderColor: Color,
) {
    val (outline, active) = navigationGlyphs.getValue(destination)
    val capsuleBorderModifier = if (
        selected &&
        indicatorBorderColor != Color.Transparent &&
        layoutType != NavigationSuiteType.NavigationDrawer
    ) {
        val pillWidth = if (layoutType == NavigationSuiteType.NavigationBar) 64.dp else 56.dp
        Modifier.drawBehind {
            val w = pillWidth.toPx()
            val h = 32.dp.toPx()
            val strokePx = 1.dp.toPx()
            drawRoundRect(
                color = indicatorBorderColor,
                topLeft = Offset((size.width - w) * 0.5f, (size.height - h) * 0.5f),
                size = Size(w, h),
                cornerRadius = CornerRadius(h * 0.5f, h * 0.5f),
                style = Stroke(width = strokePx),
            )
        }
    } else {
        Modifier
    }
    RavenMorphIcon(
        glyph = if (selected) active else outline,
        size = 24.dp,
        strokeWidth = 2.dp,
        springPreset = MorphSpringPreset.SNAPPY,
        contentDescription = null,
        modifier = capsuleBorderModifier,
    )
}

private val navigationGlyphs = mapOf(
    RavenTopDestination.HOME to (RavenMorphIcons.HomeOutline to RavenMorphIcons.HomeActive),
    RavenTopDestination.EXPLORE to (RavenMorphIcons.ExploreOutline to RavenMorphIcons.ExploreActive),
    RavenTopDestination.SEARCH to (RavenMorphIcons.SearchOutline to RavenMorphIcons.SearchActive),
    RavenTopDestination.LIBRARY to (RavenMorphIcons.LibraryOutline to RavenMorphIcons.LibraryActive),
    RavenTopDestination.PROFILE to (RavenMorphIcons.ProfileOutline to RavenMorphIcons.ProfileActive),
)
