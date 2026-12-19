package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationRailDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlin.math.roundToInt

@Composable
internal fun rememberNavigationVisibilityFraction(
    visible: Boolean,
    motionReduced: Boolean,
): () -> Float {
    val target = if (visible) 1f else 0f
    val progress = animateFloatAsState(
        targetValue = target,
        animationSpec = if (motionReduced) snap() else tween(
            durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyStandardEasing,
        ),
        label = "ravenNavigationVisibility",
    )
    return remember(motionReduced, target, progress) {
        { if (motionReduced) target else progress.value }
    }
}

@Composable
internal fun RavenNavigationLayout(
    layoutType: NavigationSuiteType,
    reserveNavigationSpace: Boolean,
    navigationFraction: () -> Float,
    navigation: @Composable () -> Unit,
    content: @Composable (WindowInsets) -> Unit,
) {
    val isBottomBar = layoutType == NavigationSuiteType.NavigationBar
    val occupiedInsets = if (reserveNavigationSpace) navigationOccupiedInsets(layoutType) else WindowInsets(0, 0, 0, 0)
    Layout(
        modifier = Modifier.clipToBounds(),
        content = {
            Box { navigation() }
            Box { content(occupiedInsets) }
        },
    ) { measurables, constraints ->
        val navigationPlaceable = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        // v4.0: edge-to-edge content for COMPACT bottom navigation — the floating glass capsule
        // overlays content (which reserves its own bottom padding) so it floats over scrolling content.
        val startSpace = if (reserveNavigationSpace && !isBottomBar) navigationPlaceable.width else 0
        val bottomSpace = 0
        val contentPlaceable = measurables[1].measure(Constraints.fixed(width - startSpace, height))

        layout(width, height) {
            contentPlaceable.placeRelative(startSpace, 0)
            val fraction = navigationFraction()
            if (fraction > 0f) {
                val navigationX = if (isBottomBar) 0 else (navigationPlaceable.width * (fraction - 1f)).roundToInt()
                val navigationY = if (isBottomBar) height - (navigationPlaceable.height * fraction).roundToInt() else 0
                navigationPlaceable.placeRelativeWithLayer(navigationX, navigationY) { alpha = fraction }
            }
        }
    }
}

@Composable
private fun navigationOccupiedInsets(layoutType: NavigationSuiteType): WindowInsets {
    val (componentInsets, occupiedSide) = when (layoutType) {
        NavigationSuiteType.NavigationBar -> NavigationBarDefaults.windowInsets to WindowInsetsSides.Bottom
        NavigationSuiteType.NavigationRail -> NavigationRailDefaults.windowInsets to WindowInsetsSides.Start
        else -> DrawerDefaults.windowInsets to WindowInsetsSides.Start
    }
    return componentInsets.union(WindowInsets.displayCutout).only(occupiedSide)
}
