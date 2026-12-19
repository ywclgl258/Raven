package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.ravenLiquidGlassPress
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/** Standard navigation rail width (`dp`) for MEDIUM (`600..839dp`) windows. */
const val RAVEN_STANDARD_RAIL_WIDTH_DP: Int = 72

/** Extended navigation rail width (`dp`) for EXPANDED (`840..1199dp`) non-SHORT windows. */
const val RAVEN_EXTENDED_RAIL_WIDTH_DP: Int = 96

/** Test tag attached to the extended `96dp` navigation rail surface. */
const val RAVEN_EXTENDED_RAIL_TAG: String = "rail_extended"

/** Test tag attached to the collapse/expand toggle button inside the extended rail. */
const val RAVEN_RAIL_TOGGLE_TAG: String = "rail_extended_toggle"

private val FloatingRailCellHeight = 58.dp
private val FloatingRailCellSpacing = 4.dp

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
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val indicatorBorder = resolveNavActiveIndicatorBorderColor(colors, reduceTransparency)
    val lensVisuals = rememberNavSelectionLensVisuals(colors, reduceTransparency, indicatorBorder)
    val selectedIconColor = if (reduceTransparency) colors.inkPrimary else colors.crimson
    val unselectedColor = if (reduceTransparency) colors.inkSecondary else colors.inkPrimary.copy(alpha = 0.78f)
    val railWidth = if (railExtended) RAVEN_EXTENDED_RAIL_WIDTH_DP.dp else RAVEN_STANDARD_RAIL_WIDTH_DP.dp
    val extendedTag = if (railExtended) Modifier.testTag(RAVEN_EXTENDED_RAIL_TAG) else Modifier
    val selectedIndex = RavenTopDestination.entries.indexOf(currentDestination).coerceAtLeast(0)
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (motionReduced) snap() else spring(dampingRatio = 0.80f, stiffness = 440f, visibilityThreshold = 0.001f),
        label = "ravenFloatingRailLens",
    )
    Column(
        modifier = modifier.width(railWidth).then(extendedTag).padding(FloatingNavTrackInset),
        horizontalAlignment = Alignment.CenterHorizontally,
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
        Box(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(FloatingRailCellHeight)
                    .graphicsLayer {
                        val idx = if (motionReduced) selectedIndex.toFloat() else animatedIndex
                        translationY = idx * (FloatingRailCellHeight + FloatingRailCellSpacing).toPx()
                        if (!motionReduced) {
                            val stretch = sin(abs(idx - floor(idx)) * PI.toFloat())
                            scaleY = 1f + 0.14f * stretch
                            scaleX = 1f - 0.045f * stretch
                        }
                    }
                    .clip(FloatingNavSelectionShape)
                    .background(lensVisuals.fill, FloatingNavSelectionShape)
                    .border(lensVisuals.rimWidth, lensVisuals.rim, FloatingNavSelectionShape),
            )
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FloatingRailCellSpacing),
            ) {
                RavenTopDestination.entries.forEach { destination ->
                    RavenFloatingRailItem(
                        destination, destination == currentDestination, badges[destination] ?: 0,
                        interactive, indicatorBorder, selectedIconColor, unselectedColor,
                    ) { onDestinationSelected(destination) }
                }
            }
        }
    }
}

@Composable
private fun RavenFloatingRailItem(
    destination: RavenTopDestination,
    selected: Boolean,
    badgeCount: Int,
    interactive: Boolean,
    indicatorBorder: Color,
    selectedIconColor: Color,
    unselectedColor: Color,
    onSelect: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(FloatingRailCellHeight)
            .ravenNavItemModifier(destination, selected, interactive, NavigationSuiteType.NavigationRail, indicatorBorder)
            .ravenLiquidGlassPress(interactionSource = interaction, enabled = interactive, swellScale = 1.045f)
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab) {
                if (interactive) {
                    if (!selected) feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                    onSelect()
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) selectedIconColor else unselectedColor) {
            BadgedBox(
                badge = {
                    if (badgeCount > 0) {
                        RavenPopBadge(count = badgeCount, containerColor = colors.crimsonFill, contentColor = colors.onCrimsonFill)
                    }
                },
            ) {
                RavenNavDestinationIcon(destination, selected, NavigationSuiteType.NavigationRail, indicatorBorder)
            }
        }
        CompositionLocalProvider(LocalContentColor provides if (selected) colors.inkPrimary else unselectedColor) {
            RavenNavDestinationLabel(destination.label, selected)
        }
    }
}
