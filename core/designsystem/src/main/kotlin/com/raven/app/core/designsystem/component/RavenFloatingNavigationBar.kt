package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenContinuousRoundedShape
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.ravenLiquidGlassPress
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/** Outer floating G2 dock (`32.dp`) paired with `4.dp` track inset -> concentric `28.dp` G2 droplet lens. */
internal val FloatingNavCapsuleShape = RavenContinuousRoundedShape(32.dp)
internal val FloatingNavTrackInset: Dp = 4.dp
internal val FloatingNavSelectionShape = RavenContinuousRoundedShape(28.dp)

@Immutable
internal data class NavSelectionLensVisuals(
    val fill: Brush,
    val rim: Brush,
    val rimWidth: Dp,
)

@Composable
internal fun rememberNavSelectionLensVisuals(
    colors: RavenExtendedColors,
    reduceTransparency: Boolean,
    indicatorBorder: Color,
): NavSelectionLensVisuals = remember(colors.surface3, colors.crimson, reduceTransparency, indicatorBorder) {
    if (reduceTransparency) {
        NavSelectionLensVisuals(
            fill = SolidColor(colors.surface3),
            rim = SolidColor(indicatorBorder),
            rimWidth = 1.dp,
        )
    } else {
        NavSelectionLensVisuals(
            fill = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.215f),
                0.48f to Color.White.copy(alpha = 0.085f),
                1f to Color.White.copy(alpha = 0.145f),
            ),
            rim = Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.46f),
                0.38f to Color.White.copy(alpha = 0.06f),
                0.72f to Color.White.copy(alpha = 0.05f),
                1f to Color.White.copy(alpha = 0.26f),
            ),
            rimWidth = 0.65.dp,
        )
    }
}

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
    val motionReduced = LocalMotionReduced.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val indicatorBorder = resolveNavActiveIndicatorBorderColor(colors, reduceTransparency)
    val lensVisuals = rememberNavSelectionLensVisuals(colors, reduceTransparency, indicatorBorder)
    val selectedIconColor = if (reduceTransparency) colors.inkPrimary else colors.crimson
    val unselectedColor = if (reduceTransparency) colors.inkSecondary else colors.inkPrimary.copy(alpha = 0.76f)
    val selectedIndex = RavenTopDestination.entries.indexOf(currentDestination).coerceAtLeast(0)
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (motionReduced) snap() else spring(dampingRatio = 0.80f, stiffness = 440f, visibilityThreshold = 0.001f),
        label = "ravenFloatingNavLens",
    )
    Box(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        RavenGlassSurface(
            modifier = modifier.widthIn(max = 396.dp).fillMaxWidth(),
            variant = RavenGlassVariant.Regular,
            tier = RavenMaterialTier.REGULAR,
            shape = FloatingNavCapsuleShape,
            borderColor = if (reduceTransparency) colors.outlineSubtle else colors.lightRimTop,
            borderWidth = 0.55.dp,
            refractionCornerRadius = 32.dp,
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(FloatingNavTrackInset)) {
                val slotWidth = maxWidth / RavenTopDestination.entries.size
                Box(
                    modifier = Modifier
                        .matchParentSize(),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(slotWidth)
                            .fillMaxHeight()
                            .graphicsLayer {
                                val idx = if (motionReduced) selectedIndex.toFloat() else animatedIndex
                                translationX = (if (isRtl) -1f else 1f) * size.width * idx
                                if (!motionReduced) {
                                    val stretch = sin(abs(idx - floor(idx)) * PI.toFloat())
                                    scaleX = 1f + 0.14f * stretch
                                    scaleY = 1f - 0.045f * stretch
                                }
                            }
                            .clip(FloatingNavSelectionShape)
                            .background(lensVisuals.fill, FloatingNavSelectionShape)
                            .border(lensVisuals.rimWidth, lensVisuals.rim, FloatingNavSelectionShape),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RavenTopDestination.entries.forEach { destination ->
                        RavenFloatingNavItem(
                            destination, destination == currentDestination, badges[destination] ?: 0,
                            interactive, indicatorBorder, selectedIconColor, unselectedColor,
                        ) { onDestinationSelected(destination) }
                    }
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
            .heightIn(min = 54.dp)
            .ravenNavItemModifier(destination, selected, interactive, NavigationSuiteType.NavigationBar, indicatorBorder)
            .ravenLiquidGlassPress(interactionSource = interaction, enabled = interactive, swellScale = 1.045f)
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab) {
                if (interactive) {
                    if (!selected) feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                    onSelect()
                }
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) selectedIconColor else unselectedColor) {
            BadgedBox(
                badge = {
                    if (badgeCount > 0) {
                        RavenPopBadge(count = badgeCount, containerColor = colors.crimsonFill, contentColor = colors.onCrimsonFill)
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
