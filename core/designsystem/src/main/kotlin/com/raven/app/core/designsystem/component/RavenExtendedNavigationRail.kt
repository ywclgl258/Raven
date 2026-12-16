package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass

/** Standard navigation rail width (`dp`) for MEDIUM (`600..839dp`) windows. */
const val RAVEN_STANDARD_RAIL_WIDTH_DP: Int = 72

/** Extended navigation rail width (`dp`) for EXPANDED (`840..1199dp`) non-SHORT windows. */
const val RAVEN_EXTENDED_RAIL_WIDTH_DP: Int = 96

/** Test tag attached to the extended `96dp` navigation rail surface. */
const val RAVEN_EXTENDED_RAIL_TAG: String = "rail_extended"

/** Test tag attached to the collapse/expand toggle button inside the extended rail. */
const val RAVEN_RAIL_TOGGLE_TAG: String = "rail_extended_toggle"

/**
 * Returns `true` when [layoutType] is a start-side rail on an EXPANDED (`840..1199dp`) window
 * that is not degraded to [RavenHeightClass.SHORT].
 */
fun isExtendedNavigationRailEligible(
    layoutType: NavigationSuiteType,
    widthDp: Int,
    heightDp: Int,
): Boolean = layoutType == NavigationSuiteType.NavigationRail &&
    widthDp in RavenLayout.BREAKPOINT_LG_DP until RavenLayout.BREAKPOINT_DESKTOP_DP &&
    resolveRavenHeightClass(heightDp) != RavenHeightClass.SHORT

/** Resolves the effective rail width (`48dp` SHORT / `96dp` extended EXPANDED / `72dp` standard). */
fun resolveNavigationRailWidthDp(
    layoutType: NavigationSuiteType,
    widthDp: Int,
    heightDp: Int,
    railExtended: Boolean,
): Int = when {
    isCompactShortNavigationRail(layoutType, heightDp) -> RAVEN_SHORT_RAIL_MIN_WIDTH_DP
    isExtendedNavigationRailEligible(layoutType, widthDp, heightDp) && railExtended -> RAVEN_EXTENDED_RAIL_WIDTH_DP
    else -> RAVEN_STANDARD_RAIL_WIDTH_DP
}

@Composable
internal fun RavenExtendedNavigationRail(
    interactive: Boolean,
    currentDestination: RavenTopDestination,
    badges: Map<RavenTopDestination, Int>,
    onDestinationSelected: (RavenTopDestination) -> Unit,
    railExtended: Boolean,
    onToggleRailExtended: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val reduceTransparency = LocalReduceTransparency.current
    val itemColors = ravenRailItemColors(colors, reduceTransparency)
    val indicatorBorder = resolveNavActiveIndicatorBorderColor(colors, reduceTransparency)
    val railWidth = if (railExtended) RAVEN_EXTENDED_RAIL_WIDTH_DP.dp else RAVEN_STANDARD_RAIL_WIDTH_DP.dp
    val extendedTag = if (railExtended) Modifier.testTag(RAVEN_EXTENDED_RAIL_TAG) else Modifier
    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(railWidth)
            .then(extendedTag)
            .selectableGroup()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onToggleRailExtended != null) {
            RavenIconButton(
                icon = if (railExtended) RavenIcons.AutoMirrored.ArrowBack else RavenIcons.AutoMirrored.ArrowForward,
                contentDescription = if (railExtended) "收起导航栏" else "展开导航栏",
                onClick = { if (interactive) onToggleRailExtended() },
                enabled = interactive,
                tint = colors.inkSecondary,
                iconSize = 20.dp,
                modifier = Modifier.testTag(RAVEN_RAIL_TOGGLE_TAG),
            )
            Spacer(Modifier.height(4.dp))
        }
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
                label = { RavenNavDestinationLabel(destination.label, selected) },
                alwaysShowLabel = true,
                colors = itemColors,
                modifier = Modifier.ravenNavItemModifier(
                    destination = destination,
                    selected = selected,
                    interactive = interactive,
                    layoutType = NavigationSuiteType.NavigationRail,
                    indicatorBorder = indicatorBorder,
                ),
            )
        }
    }
}
