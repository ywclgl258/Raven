package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.animateBounds
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import com.raven.app.core.designsystem.theme.RavenShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenDarkTheme
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.rememberRavenEmphasisTextStyle
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass
import kotlin.math.roundToInt

/** Default master-list pane width on expanded tablet / unfolded foldable layouts (`840..1199dp`). */
const val RAVEN_LIST_PANE_COMPACT_DP: Int = 360

/** Wider master-list pane width on large desktop / tablet windows (`1200..1599dp`). */
const val RAVEN_LIST_PANE_WIDE_DP: Int = 400

/** Extra-large master-list pane width on ultra-wide viewports (`>= 1600dp`). */
const val RAVEN_LIST_PANE_EXTRA_LARGE_DP: Int = 440

/**
 * Pure helper determining whether ([widthDp], [heightDp]) enters split list-detail layout.
 * Disabled on [RavenHeightClass.SHORT] (`< 480dp`) so landscape phones stay single-pane.
 */
fun resolveListDetailExpanded(
    widthDp: Int,
    heightDp: Int = Int.MAX_VALUE,
): Boolean = widthDp >= RavenLayout.BREAKPOINT_LG_DP &&
    resolveRavenHeightClass(heightDp) != RavenHeightClass.SHORT

/**
 * Pure helper resolving adaptive master-list pane width in `dp` (`0` on single-pane or SHORT
 * layouts, `360dp` for `840..1199dp`, `400dp` for `1200..1599dp`, `440dp` for `>= 1600dp`).
 */
fun resolveListDetailPaneWidthDp(
    widthDp: Int,
    heightDp: Int = Int.MAX_VALUE,
): Int = when {
    !resolveListDetailExpanded(widthDp, heightDp) -> 0
    widthDp < RavenLayout.BREAKPOINT_DESKTOP_DP -> RAVEN_LIST_PANE_COMPACT_DP
    widthDp < RavenLayout.BREAKPOINT_XL_DP -> RAVEN_LIST_PANE_WIDE_DP
    else -> RAVEN_LIST_PANE_EXTRA_LARGE_DP
}

/**
 * Shared [BoundsTransform] for Lookahead adaptive container transitions: uses Raven's gentle
 * spatial gravity spring by default and snaps instantaneously when [motionReduced] is enabled.
 */
fun ravenAdaptiveBoundsTransform(motionReduced: Boolean): BoundsTransform = if (motionReduced) {
    BoundsTransform { _, _ -> snap() }
} else {
    BoundsTransform { _, _ -> RavenMotion.gentleSpatialSpringSpec() }
}

internal fun resolveListDetailAvailableWidthDp(
    hasBoundedWidth: Boolean,
    maxWidthDp: Float,
    fallbackWindowWidthDp: Int,
): Int = if (hasBoundedWidth && maxWidthDp.isFinite() && maxWidthDp > 0f) {
    maxWidthDp.roundToInt()
} else {
    fallbackWindowWidthDp.coerceAtLeast(0)
}

/** One measured list-detail decision set, shared by the layout and any chrome rendered above it. */
@Immutable
data class RavenListDetailMetrics(
    val availableWidthDp: Int,
    val expanded: Boolean,
    val paneWidthDp: Int,
)

/**
 * Resolves the same list-detail decisions [RavenListDetailLayout] makes, from the **caller's** own
 * measured constraints. Chrome rendered outside the layout (e.g. a page top bar that hides the site
 * pill while a master pane is visible) must use this instead of deriving from the raw window width,
 * which includes the NavigationRail and therefore flips to split layout earlier than the pane does.
 */
@Composable
fun BoxWithConstraintsScope.rememberRavenListDetailMetrics(): RavenListDetailMetrics {
    val windowSize = rememberRavenWindowSize()
    val availableWidthDp = resolveListDetailAvailableWidthDp(
        hasBoundedWidth = constraints.hasBoundedWidth,
        maxWidthDp = maxWidth.value,
        fallbackWindowWidthDp = windowSize.widthDp,
    )
    return RavenListDetailMetrics(
        availableWidthDp = availableWidthDp,
        expanded = resolveListDetailExpanded(availableWidthDp, windowSize.heightDp),
        paneWidthDp = resolveListDetailPaneWidthDp(availableWidthDp, windowSize.heightDp),
    )
}

/**
 * Adaptive two-pane list-detail layout measuring its own available content width via
 * [BoxWithConstraints] so a surrounding NavigationRail or PermanentDrawer never causes dual panes
 * to squeeze the detail viewport.
 */
@Composable
fun RavenListDetailLayout(
    listPane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    compactList: Boolean = false,
    detailPane: @Composable (expanded: Boolean) -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    val boundsTransform = remember(motionReduced) { ravenAdaptiveBoundsTransform(motionReduced) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val metrics = rememberRavenListDetailMetrics()
        // Short navigation labels need less room than two-line master records.
        val paneWidth = if (compactList && LocalDensity.current.fontScale < 1.3f) {
            (metrics.availableWidthDp * 0.28f).roundToInt().coerceIn(240, 320)
        } else {
            metrics.paneWidthDp.coerceAtLeast(RAVEN_LIST_PANE_COMPACT_DP)
        }
        val layoutBoost = rememberRavenMotionBoost(trigger = metrics.expanded to paneWidth)
        RavenListDetailPaneRow(
            expanded = metrics.expanded,
            paneWidthDp = paneWidth,
            motionReduced = motionReduced,
            layoutBoost = layoutBoost,
            boundsTransform = boundsTransform,
            listPane = listPane,
            detailPane = detailPane,
        )
    }
}

@Composable
private fun RavenListDetailPaneRow(
    expanded: Boolean,
    paneWidthDp: Int,
    motionReduced: Boolean,
    layoutBoost: Boolean,
    boundsTransform: BoundsTransform,
    listPane: @Composable () -> Unit,
    detailPane: @Composable (expanded: Boolean) -> Unit,
) {
    val colors = LocalRavenColors.current
    LookaheadScope {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .ravenMotionFrameRate(active = layoutBoost),
        ) {
            AnimatedVisibility(
                visible = expanded,
                enter = if (motionReduced) {
                    fadeIn(snap())
                } else {
                    expandHorizontally(animationSpec = RavenMotion.gentleSpatialSpringSpec()) +
                        fadeIn(tween(RavenMotion.CONTENT_REVEAL_MS, easing = RavenMotion.HarmonyDecelerationEasing))
                },
                exit = if (motionReduced) {
                    fadeOut(snap())
                } else {
                    shrinkHorizontally(animationSpec = RavenMotion.gentleSpatialSpringSpec()) +
                        fadeOut(tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyStandardEasing))
                },
            ) {
                Row(modifier = Modifier.fillMaxHeight()) {
                    Box(
                        modifier = Modifier
                            .width(paneWidthDp.dp)
                            .fillMaxHeight()
                            .animateBounds(lookaheadScope = this@LookaheadScope, boundsTransform = boundsTransform)
                            .background(
                                if (LocalReduceTransparency.current) colors.surface1 else colors.surface1.copy(alpha = 0.45f),
                            ),
                    ) {
                        listPane()
                    }
                    VerticalDivider(thickness = 0.5.dp, color = colors.hairline)
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .animateBounds(lookaheadScope = this@LookaheadScope, boundsTransform = boundsTransform),
            ) {
                detailPane(expanded)
            }
        }
    }
}

private val SidebarRowShape = RavenShapes.CardShape

@Composable
fun RavenListDetailItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val darkTheme = LocalRavenDarkTheme.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val emphasisState = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (motionReduced) snap() else tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyStandardEasing),
        label = "ravenListDetailItemEmphasis",
    )
    val labelStyle = rememberRavenEmphasisTextStyle(
        baseStyle = MaterialTheme.typography.bodyLarge,
        emphasisProvider = { emphasisState.value },
        restWeight = FontWeight.Medium,
        emphasizedWeight = FontWeight.SemiBold,
    )
    val labelMaxLines = if (LocalDensity.current.fontScale >= 1.3f) Int.MAX_VALUE else 2
    val selectedSurfaceModifier = if (selected) {
        val fill = if (reduceTransparency || !darkTheme) colors.surface2 else Color.White.copy(alpha = 0.10f)
        val borderBrush = if (reduceTransparency) {
            Brush.verticalGradient(listOf(colors.outlineSubtle, colors.outlineSubtle))
        } else {
            Brush.linearGradient(
                0f to Color.White.copy(alpha = if (darkTheme) 0.34f else 0.70f),
                0.5f to Color.White.copy(alpha = if (darkTheme) 0.08f else 0.20f),
                1f to Color.White.copy(alpha = if (darkTheme) 0.16f else 0.35f),
            )
        }
        Modifier.background(fill, SidebarRowShape).border(0.75.dp, borderBrush, SidebarRowShape)
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .ravenFocusRing(focused = isFocused, shape = SidebarRowShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clip(SidebarRowShape)
            .then(selectedSurfaceModifier)
            .ravenInteractiveLight(interactionSource, SidebarRowShape, glowColor = colors.interactiveGlow)
            .semantics { this.selected = selected }
            .clickable(interactionSource = interactionSource, indication = null, role = Role.Tab) {
                feedback.perform(if (selected) RavenFeedbackEffect.TAP else RavenFeedbackEffect.TAB_SWITCH)
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (selected) {
            Box(Modifier.width(3.dp).height(16.dp).clip(CircleShape).background(colors.crimson))
        }
        Text(
            text = label,
            style = labelStyle,
            color = if (selected) colors.inkPrimary else colors.inkSecondary,
            maxLines = labelMaxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
