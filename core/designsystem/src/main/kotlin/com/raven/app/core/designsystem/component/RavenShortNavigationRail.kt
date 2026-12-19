package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemColors
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass

/** Compact navigation rail width (`dp`) used under [RavenHeightClass.SHORT]. */
internal const val RAVEN_SHORT_RAIL_MIN_WIDTH_DP: Int = 48

/** Pure helper determining whether [layoutType] should use the compact scrollable SHORT rail. */
internal fun isCompactShortNavigationRail(
    layoutType: NavigationSuiteType,
    heightDp: Int,
): Boolean = layoutType == NavigationSuiteType.NavigationRail &&
    resolveRavenHeightClass(heightDp) == RavenHeightClass.SHORT

@Composable
internal fun ravenRailItemColors(
    colors: RavenExtendedColors,
    reduceTransparency: Boolean,
): NavigationRailItemColors {
    val activeIndicator = if (reduceTransparency) colors.surface3 else Color.White.copy(alpha = 0.16f)
    val selectedIcon = if (reduceTransparency) colors.inkPrimary else colors.crimson
    val unselected = if (reduceTransparency) colors.inkSecondary else colors.inkPrimary.copy(alpha = 0.82f)
    return NavigationRailItemDefaults.colors(
        selectedIconColor = selectedIcon,
        selectedTextColor = colors.inkPrimary,
        indicatorColor = activeIndicator,
        unselectedIconColor = unselected,
        unselectedTextColor = unselected,
        disabledIconColor = colors.inkTertiary,
        disabledTextColor = colors.inkTertiary,
    )
}

@Composable
internal fun RavenShortNavigationRail(
    interactive: Boolean,
    currentDestination: RavenTopDestination,
    badges: Map<RavenTopDestination, Int>,
    onDestinationSelected: (RavenTopDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val reduceTransparency = LocalReduceTransparency.current
    val itemColors = ravenRailItemColors(colors, reduceTransparency)
    val indicatorBorder = resolveNavActiveIndicatorBorderColor(colors, reduceTransparency)
    Column(
        modifier = modifier
            .fillMaxHeight()
            .widthIn(min = RAVEN_SHORT_RAIL_MIN_WIDTH_DP.dp)
            .verticalScroll(rememberScrollState())
            .selectableGroup()
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        RavenTopDestination.entries.forEach { destination ->
            val selected = destination == currentDestination
            val badgeCount = badges[destination] ?: 0
            NavigationRailItem(
                selected = selected,
                onClick = {
                    if (interactive) {
                        if (!selected) feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                        onDestinationSelected(destination)
                    }
                },
                icon = {
                    BadgedBox(
                        badge = {
                            if (badgeCount > 0) {
                                RavenPopBadge(
                                    count = badgeCount,
                                    containerColor = colors.crimsonFill,
                                    contentColor = colors.onCrimsonFill,
                                )
                            }
                        },
                    ) {
                        RavenNavDestinationIcon(destination, selected, NavigationSuiteType.NavigationRail, indicatorBorder)
                    }
                },
                label = null,
                alwaysShowLabel = false,
                colors = itemColors,
                modifier = Modifier
                    .ravenNavItemModifier(
                        destination = destination,
                        selected = selected,
                        interactive = interactive,
                        layoutType = NavigationSuiteType.NavigationRail,
                        indicatorBorder = indicatorBorder,
                    )
                    .semantics { contentDescription = destination.label },
            )
        }
    }
}
