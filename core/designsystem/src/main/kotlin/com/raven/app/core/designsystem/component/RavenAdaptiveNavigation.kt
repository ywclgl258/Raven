package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuite
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItemColors
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.rememberRavenEmphasisTextStyle

@Composable
internal fun RavenAdaptiveNavigation(
    layoutType: NavigationSuiteType,
    interactive: Boolean,
    currentDestination: RavenTopDestination,
    badges: Map<RavenTopDestination, Int>,
    onDestinationSelected: (RavenTopDestination) -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val navSurfaceColor = if (LocalReduceTransparency.current) colors.surface1 else colors.floatingBarScrim
    val itemColors = ravenNavigationItemColors(colors)
    val navigationSafety = if (layoutType == NavigationSuiteType.NavigationBar) {
        WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    } else {
        WindowInsets.displayCutout.union(WindowInsets.captionBar)
            .only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)
    }

    NavigationSuite(
        modifier = Modifier.background(navSurfaceColor).windowInsetsPadding(navigationSafety),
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
        RavenTopDestination.entries.forEach { destination ->
            val selected = destination == currentDestination
            val badgeCount = badges[destination] ?: 0
            val itemModifier = Modifier.testTag(destination.testTag)
            item(
                selected = selected,
                onClick = {
                    if (interactive) {
                        if (!selected) feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                        onDestinationSelected(destination)
                    }
                },
                modifier = if (interactive) itemModifier else itemModifier
                    .focusProperties { canFocus = false }
                    .semantics { hideFromAccessibility() },
                icon = { RavenNavDestinationIcon(destination, selected) },
                label = { RavenNavDestinationLabel(destination.label, selected) },
                badge = if (badgeCount > 0) {
                    {
                        RavenPopBadge(
                            count = badgeCount,
                            containerColor = colors.crimsonFill,
                            contentColor = colors.inkPrimary,
                        )
                    }
                } else {
                    null
                },
                colors = itemColors,
            )
        }
    }
}

@Composable
private fun ravenNavigationItemColors(colors: RavenExtendedColors): NavigationSuiteItemColors =
    NavigationSuiteDefaults.itemColors(
        navigationBarItemColors = NavigationBarItemDefaults.colors(
            selectedIconColor = colors.crimson,
            selectedTextColor = colors.crimson,
            indicatorColor = Color.Transparent,
            unselectedIconColor = colors.inkSecondary,
            unselectedTextColor = colors.inkSecondary,
            disabledIconColor = colors.inkTertiary,
            disabledTextColor = colors.inkTertiary,
        ),
        navigationRailItemColors = NavigationRailItemDefaults.colors(
            selectedIconColor = colors.crimson,
            selectedTextColor = colors.crimson,
            indicatorColor = Color.Transparent,
            unselectedIconColor = colors.inkSecondary,
            unselectedTextColor = colors.inkSecondary,
            disabledIconColor = colors.inkTertiary,
            disabledTextColor = colors.inkTertiary,
        ),
        navigationDrawerItemColors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = colors.crimson.copy(alpha = 0.14f),
            unselectedContainerColor = Color.Transparent,
            selectedIconColor = colors.crimson,
            unselectedIconColor = colors.inkSecondary,
            selectedTextColor = colors.crimson,
            unselectedTextColor = colors.inkSecondary,
        ),
    )

@Composable
private fun RavenNavDestinationLabel(label: String, selected: Boolean) {
    val motionReduced = LocalMotionReduced.current
    val emphasisState = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (motionReduced) snap() else tween(
            durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyStandardEasing,
        ),
        label = "ravenNavLabelEmphasis",
    )
    val labelStyle = rememberRavenEmphasisTextStyle(
        baseStyle = MaterialTheme.typography.labelSmall,
        emphasisProvider = { emphasisState.value },
        restWeight = FontWeight.Medium,
        emphasizedWeight = FontWeight.SemiBold,
    )
    Text(text = label, style = labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun RavenNavDestinationIcon(destination: RavenTopDestination, selected: Boolean) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val scaleBoost = rememberRavenMotionBoost(trigger = selected, durationMillis = 360L)
    val activeProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
        label = "ravenNavCradleAlpha",
    )
    val iconScaleState = animateFloatAsState(
        targetValue = if (selected) 1.08f else 1.0f,
        animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
        label = "ravenNavIconScale",
    )
    val glyph = when (destination) {
        RavenTopDestination.HOME -> if (selected) RavenMorphIcons.HomeActive else RavenMorphIcons.HomeOutline
        RavenTopDestination.EXPLORE -> if (selected) RavenMorphIcons.ExploreActive else RavenMorphIcons.ExploreOutline
        RavenTopDestination.SEARCH -> if (selected) RavenMorphIcons.SearchActive else RavenMorphIcons.SearchOutline
        RavenTopDestination.LIBRARY -> if (selected) RavenMorphIcons.LibraryActive else RavenMorphIcons.LibraryOutline
        RavenTopDestination.PROFILE -> if (selected) RavenMorphIcons.ProfileActive else RavenMorphIcons.ProfileOutline
    }
    Box(
        modifier = Modifier
            .size(width = 52.dp, height = 32.dp)
            .ravenBurstFeedback(trigger = selected, burstColor = colors.crimson)
            .ravenSquashPress(),
        contentAlignment = Alignment.Center,
    ) {
        if (activeProgress > 0.02f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        val progress = activeProgress.coerceIn(0f, 1f)
                        alpha = progress
                        scaleX = 0.84f + 0.16f * progress
                        scaleY = 0.88f + 0.12f * progress
                    }
                    .clip(RavenShapes.PillShape)
                    .background(
                        if (reduceTransparency) {
                            Brush.verticalGradient(listOf(colors.surface3, colors.surface3))
                        } else {
                            Brush.verticalGradient(listOf(colors.crimson.copy(alpha = 0.20f), colors.surface3.copy(alpha = 0.52f)))
                        },
                    )
                    .border(
                        width = 0.5.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(colors.crimson.copy(alpha = 0.42f), colors.lightRimBottom),
                        ),
                        shape = RavenShapes.PillShape,
                    ),
            ) {
                Box(
                    modifier = Modifier.align(Alignment.TopCenter).width(16.dp).height(2.dp)
                        .clip(CircleShape).background(colors.crimson),
                )
            }
        }
        RavenMorphIcon(
            glyph = glyph,
            size = 24.dp,
            strokeWidth = 2.dp,
            springPreset = MorphSpringPreset.SNAPPY,
            contentDescription = null,
            modifier = Modifier.ravenMotionFrameRate(active = scaleBoost, withLayer = false).graphicsLayer {
                val scale = iconScaleState.value
                scaleX = scale
                scaleY = scale
            },
        )
    }
}
