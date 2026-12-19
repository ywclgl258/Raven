package com.raven.app.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.ravenSpringPress

/** Fixed 32dp capsule corners keep a pill profile at 100% font scale without clipping items at 200%. */
internal val FloatingNavCapsuleShape = RoundedCornerShape(32.dp)

@Composable
internal fun RavenFloatingNavigationBar(
    interactive: Boolean,
    currentDestination: RavenTopDestination,
    badges: Map<RavenTopDestination, Int>,
    onDestinationSelected: (RavenTopDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val indicatorBorder = resolveNavActiveIndicatorBorderColor(colors, reduceTransparency)
    val selectedIconColor = if (reduceTransparency) colors.inkPrimary else colors.crimson
    val unselectedColor = if (reduceTransparency) colors.inkSecondary else colors.inkPrimary.copy(alpha = 0.72f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        RavenGlassSurface(
            modifier = modifier.fillMaxWidth(),
            variant = RavenGlassVariant.Regular,
            tier = RavenMaterialTier.REGULAR,
            shape = FloatingNavCapsuleShape,
            borderColor = if (reduceTransparency) colors.outlineSubtle else colors.lightRimTop,
            borderWidth = 0.85.dp,
            refractionCornerRadius = 32.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .selectableGroup()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenTopDestination.entries.forEach { destination ->
                    RavenFloatingNavItem(
                        destination = destination,
                        selected = destination == currentDestination,
                        badgeCount = badges[destination] ?: 0,
                        interactive = interactive,
                        indicatorBorder = indicatorBorder,
                        selectedIconColor = selectedIconColor,
                        unselectedColor = unselectedColor,
                        onSelect = { onDestinationSelected(destination) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.RavenFloatingNavItem(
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
            .weight(1f)
            .heightIn(min = 52.dp)
            .ravenNavItemModifier(
                destination, selected, interactive, NavigationSuiteType.NavigationBar, indicatorBorder,
            )
            .ravenSpringPress(interactionSource = interaction, enabled = interactive)
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
            ) {
                if (interactive) {
                    if (!selected) feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                    onSelect()
                }
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) selectedIconColor else unselectedColor) {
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
                RavenNavDestinationIcon(destination, selected, NavigationSuiteType.NavigationBar, indicatorBorder)
            }
        }
        CompositionLocalProvider(LocalContentColor provides if (selected) colors.inkPrimary else unselectedColor) {
            RavenNavDestinationLabel(destination.label, selected)
        }
    }
}
