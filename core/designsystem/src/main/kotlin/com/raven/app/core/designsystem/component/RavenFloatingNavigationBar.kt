package com.raven.app.core.designsystem.component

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlin.math.abs
import kotlin.math.roundToInt

/** Unified centered floating G2 dock (`32.dp`) with `5.dp` inset -> concentric `27.dp` active pill. */
internal val FloatingNavCapsuleShape = RavenContinuousRoundedShape(32.dp)
internal val FloatingNavTrackInset: Dp = 5.dp
internal val FloatingNavSelectionShape = RavenContinuousRoundedShape(27.dp)
internal val FloatingNavMaxWidth: Dp = 420.dp
private const val DOCK_LENS_GLIDE_SECONDS: Float = 0.115f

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

@Stable
private class FloatingNavLensState(initialIndex: Float) {
    val indexState = mutableFloatStateOf(initialIndex)
    var isAnimating by mutableStateOf(false)
}

@Composable
private fun rememberFloatingNavLensState(selectedIndex: Int, motionReduced: Boolean): FloatingNavLensState {
    val target = selectedIndex.toFloat()
    val state = remember { FloatingNavLensState(target) }
    LaunchedEffect(target, motionReduced) {
        val start = state.indexState.floatValue
        if (motionReduced || abs(target - start) < 0.001f) {
            state.indexState.floatValue = target
            state.isAnimating = false
            return@LaunchedEffect
        }
        state.isAnimating = true
        try {
            var elapsed = 0f
            var lastNanos = withFrameNanos { it }
            while (elapsed < DOCK_LENS_GLIDE_SECONDS) {
                val nowNanos = withFrameNanos { it }
                val dt = (((nowNanos - lastNanos).coerceAtLeast(0L)) / 1_000_000_000f).coerceAtMost(1f / 60f)
                lastNanos = nowNanos
                elapsed = (elapsed + dt).coerceAtMost(DOCK_LENS_GLIDE_SECONDS)
                val eased = RavenMotion.FluidEaseOut.transform(elapsed / DOCK_LENS_GLIDE_SECONDS)
                state.indexState.floatValue = start + (target - start) * eased
            }
            state.indexState.floatValue = target
        } finally {
            state.isAnimating = false
        }
    }
    return state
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
    val selectedIconColor = if (reduceTransparency) colors.inkPrimary else colors.crimson
    val unselectedColor = if (!reduceTransparency && darkTheme) colors.inkPrimary.copy(alpha = 0.80f) else colors.inkSecondary
    val selectedIndex = RavenTopDestination.entries.indexOf(currentDestination).coerceAtLeast(0)
    val lensState = rememberFloatingNavLensState(selectedIndex, motionReduced)
    Box(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        RavenGlassSurface(
            modifier = modifier
                .widthIn(max = FloatingNavMaxWidth)
                .fillMaxWidth()
                .ravenMotionFrameRate(active = !motionReduced && lensState.isAnimating, withLayer = false),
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
                Modifier.background(if (darkTheme) colors.canvas.copy(alpha = 0.48f) else colors.surface1.copy(alpha = 0.36f))
            }
            Box(Modifier.fillMaxWidth().then(veilModifier).padding(FloatingNavTrackInset)) {
                FloatingNavLensTrack(
                    slotCount = RavenTopDestination.entries.size,
                    selectedIndex = selectedIndex,
                    animatedIndex = { lensState.indexState.floatValue },
                    isRtl = isRtl,
                    motionReduced = motionReduced,
                    lensVisuals = lensVisuals,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).selectableGroup(),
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
private fun BoxScope.FloatingNavLensTrack(
    slotCount: Int,
    selectedIndex: Int,
    animatedIndex: () -> Float,
    isRtl: Boolean,
    motionReduced: Boolean,
    lensVisuals: NavSelectionLensVisuals,
) {
    Box(
        modifier = Modifier
            .matchParentSize()
            .layout { measurable, constraints ->
                val count = slotCount.coerceAtLeast(1)
                val slotWidthPx = (constraints.maxWidth.toFloat() / count).roundToInt().coerceAtLeast(0)
                val placeable = measurable.measure(Constraints.fixed(slotWidthPx, constraints.maxHeight))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.placeRelative(0, 0)
                }
            }
            .graphicsLayer {
                val idx = if (motionReduced) selectedIndex.toFloat() else animatedIndex()
                translationX = (if (isRtl) -1f else 1f) * size.width * idx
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
    selectedIconColor: Color,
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
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab) {
                if (interactive) {
                    if (!selected) feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                    onSelect()
                }
            }
            .padding(vertical = 5.dp),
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
