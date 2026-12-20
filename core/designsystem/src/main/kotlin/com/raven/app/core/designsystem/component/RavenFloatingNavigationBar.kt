package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenDarkTheme
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenContinuousRoundedShape
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ravenSpringPress
import kotlin.math.roundToInt

/** Unified centered floating G2 dock (`32.dp`) with `5.dp` inset -> concentric `27.dp` active pill. */
internal val FloatingNavCapsuleShape = RavenContinuousRoundedShape(32.dp)
internal val FloatingNavTrackInset: Dp = 5.dp
internal val FloatingNavSelectionShape = RavenContinuousRoundedShape(27.dp)
internal val FloatingNavMaxWidth: Dp = 420.dp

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
    darkTheme: Boolean = LocalRavenDarkTheme.current,
): NavSelectionLensVisuals = remember(colors.surface1, colors.surface3, colors.crimson, colors.hairline, darkTheme, reduceTransparency, indicatorBorder) {
    when {
        reduceTransparency -> NavSelectionLensVisuals(
            fill = SolidColor(colors.surface3),
            rim = SolidColor(indicatorBorder),
            rimWidth = 1.dp,
        )
        darkTheme -> NavSelectionLensVisuals(
            fill = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.16f),
                0.55f to Color.White.copy(alpha = 0.06f),
                1f to colors.crimson.copy(alpha = 0.16f),
            ),
            rim = Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.42f),
                0.42f to Color.White.copy(alpha = 0.06f),
                1f to colors.crimson.copy(alpha = 0.24f),
            ),
            rimWidth = 0.65.dp,
        )
        else -> NavSelectionLensVisuals(
            fill = Brush.verticalGradient(
                0f to colors.surface1.copy(alpha = 0.94f),
                1f to colors.surface1.copy(alpha = 0.86f),
            ),
            rim = Brush.verticalGradient(
                0f to colors.crimson.copy(alpha = 0.22f),
                1f to colors.hairline,
            ),
            rimWidth = 0.75.dp,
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
    val darkTheme = LocalRavenDarkTheme.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val indicatorBorder = resolveNavActiveIndicatorBorderColor(colors, reduceTransparency)
    val lensVisuals = rememberNavSelectionLensVisuals(colors, reduceTransparency, indicatorBorder, darkTheme)
    val unselectedColor = if (!reduceTransparency && darkTheme) colors.inkPrimary.copy(alpha = 0.80f) else colors.inkSecondary
    val selectedIndex = currentDestination.ordinal
    val lens = updateTransition(selectedIndex, label = "dockSelection")
    val position = lens.animateFloat(
        transitionSpec = { if (motionReduced) snap() else RavenMotion.navTransitionSpec() },
        label = "dockPosition",
    ) { it.toFloat() }
    Box(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        RavenGlassSurface(
            modifier = modifier
                .widthIn(max = FloatingNavMaxWidth)
                .fillMaxWidth()
                .ravenMotionFrameRate(active = !motionReduced && lens.isRunning, withLayer = false),
            variant = RavenGlassVariant.Regular,
            tier = RavenMaterialTier.THICK,
            shape = FloatingNavCapsuleShape,
            borderColor = if (reduceTransparency) colors.outlineSubtle else colors.lightRimTop,
            borderWidth = 0.65.dp,
            refractionCornerRadius = 32.dp,
        ) {
            val veilModifier = if (reduceTransparency) {
                Modifier
            } else {
                Modifier.background(colors.frostedSurfaceOverlay)
            }
            Box(Modifier.fillMaxWidth().then(veilModifier).padding(FloatingNavTrackInset)) {
                FloatingNavLensTrack(
                    slotCount = RavenTopDestination.entries.size,
                    animatedIndex = { if (motionReduced) selectedIndex.toFloat() else position.value },
                    isRtl = isRtl,
                    lensVisuals = lensVisuals,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RavenTopDestination.entries.forEach { destination ->
                        RavenFloatingNavItem(
                            destination, destination == currentDestination, badges[destination] ?: 0,
                            interactive, indicatorBorder, unselectedColor,
                        ) { onDestinationSelected(destination) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.FloatingNavLensTrack(
    slotCount: Int,
    animatedIndex: () -> Float,
    isRtl: Boolean,
    lensVisuals: NavSelectionLensVisuals,
) {
    Box(
        modifier = Modifier
            .matchParentSize()
            .layout { measurable, constraints ->
                val count = slotCount.coerceAtLeast(1)
                val slotWidthPx = (constraints.maxWidth.toFloat() / count).roundToInt().coerceAtLeast(0)
                val placeable = measurable.measure(Constraints.fixed(slotWidthPx, constraints.maxHeight))
                val stride = (constraints.maxWidth - slotWidthPx).toFloat() / (count - 1).coerceAtLeast(1)
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.placeRelativeWithLayer(0, 0) {
                        translationX = (if (isRtl) -stride else stride) * animatedIndex()
                    }
                }
            }
            .clip(FloatingNavSelectionShape)
            .background(lensVisuals.fill, FloatingNavSelectionShape)
            .border(lensVisuals.rimWidth, lensVisuals.rim, FloatingNavSelectionShape),
    )
}

@Composable
private fun RowScope.RavenFloatingNavItem(
    destination: RavenTopDestination,
    selected: Boolean,
    badgeCount: Int,
    interactive: Boolean,
    indicatorBorder: Color,
    unselectedColor: Color,
    onSelect: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    Column(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 56.dp)
            .ravenNavItemModifier(destination, selected, interactive, NavigationSuiteType.NavigationBar, indicatorBorder)
            .ravenFocusRing(focused = isFocused, shape = FloatingNavSelectionShape, enabled = interactive)
            .ravenSpringPress(interactionSource = interaction, enabled = interactive)
            .selectable(selected, interaction, indication = null, enabled = interactive, role = Role.Tab) {
                if (!selected) feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                onSelect()
            }
            .padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) colors.crimson else unselectedColor) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RavenNavDestinationIcon(destination, selected, NavigationSuiteType.NavigationBar, indicatorBorder)
                if (badgeCount > 0) {
                    RavenPopBadge(count = badgeCount, modifier = Modifier.offset(y = (-3).dp).fitDockBadge())
                }
            }
        }
        CompositionLocalProvider(LocalContentColor provides if (selected) colors.inkPrimary else unselectedColor) {
            RavenNavDestinationLabel(destination.label, selected)
        }
    }
}

/** Fit the complete count beside the icon without pushing the label down at large font scales. */
private fun Modifier.fitDockBadge() = layout { measurable, constraints ->
    val badge = measurable.measure(constraints.copy(maxWidth = Constraints.Infinity))
    val scale = minOf(1f, constraints.maxWidth.toFloat() / badge.width, 24.dp.toPx() / badge.height)
    layout((badge.width * scale).roundToInt(), (badge.height * scale).roundToInt()) {
        badge.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = scale
            scaleY = scale
        }
    }
}
