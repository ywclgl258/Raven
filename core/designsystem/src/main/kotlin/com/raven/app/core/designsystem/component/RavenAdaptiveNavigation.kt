package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun RavenAdaptiveNavigation(
    @Suppress("UNUSED_PARAMETER") layoutType: NavigationSuiteType,
    interactive: Boolean,
    currentDestination: RavenTopDestination,
    badges: Map<RavenTopDestination, Int>,
    onDestinationSelected: (RavenTopDestination) -> Unit,
) {
    val navigationSafety = WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    RavenFloatingNavigationBar(
        interactive = interactive,
        currentDestination = currentDestination,
        badges = badges,
        onDestinationSelected = onDestinationSelected,
        modifier = Modifier.windowInsetsPadding(navigationSafety),
    )
}

@Composable
internal fun RavenNavDestinationLabel(label: String, selected: Boolean) {
    val base = MaterialTheme.typography.labelLarge
    val style = remember(base, selected) {
        base.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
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
    val reduced = LocalMotionReduced.current
    val selection = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (reduced) snap() else RavenMotion.navTransitionSpec(),
        label = "dockIcon",
    )
    Icon(
        imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
        contentDescription = null,
        modifier = Modifier.size(24.dp).graphicsLayer {
            if (selected && !reduced) {
                val t = selection.value
                val lift = 4f * t * (1f - t)
                translationY = -2.dp.toPx() * lift
                scaleX = 1f + 0.08f * lift
                scaleY = scaleX
            }
        },
    )
}
