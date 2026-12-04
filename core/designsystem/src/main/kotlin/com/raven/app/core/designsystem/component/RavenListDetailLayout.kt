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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.rememberRavenEmphasisTextStyle
import com.raven.app.core.designsystem.theme.rememberRavenWindowWidthDp
import kotlin.math.roundToInt

/** Default master-list pane width on expanded tablet / unfolded foldable layouts (`840..1199dp`). */
const val RAVEN_LIST_PANE_COMPACT_DP: Int = 304

/** Wider master-list pane width on desktop / large freeform windows (`>= 1200dp`). */
const val RAVEN_LIST_PANE_WIDE_DP: Int = 340

/** Pure helper determining whether [widthDp] enters split list-detail layout. */
fun resolveListDetailExpanded(widthDp: Int): Boolean = widthDp >= RavenLayout.BREAKPOINT_LG_DP

/**
 * Pure helper resolving adaptive master-list pane width in `dp` (`0` on single-pane layouts,
 * `304dp` on expanded tablets, `340dp` on large/desktop freeform windows).
 */
fun resolveListDetailPaneWidthDp(widthDp: Int): Int = when {
    widthDp < RavenLayout.BREAKPOINT_LG_DP -> 0
    widthDp < RavenLayout.BREAKPOINT_DESKTOP_DP -> RAVEN_LIST_PANE_COMPACT_DP
    else -> RAVEN_LIST_PANE_WIDE_DP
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

/**
 * Adaptive two-pane list-detail layout measuring its own available content width via
 * [BoxWithConstraints] so a surrounding NavigationRail or PermanentDrawer never causes dual panes
 * to squeeze the detail viewport.
 */
@Composable
fun RavenListDetailLayout(
    listPane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    detailPane: @Composable (expanded: Boolean) -> Unit,
) {
    val fallbackWindowWidthDp = rememberRavenWindowWidthDp()
    val motionReduced = LocalMotionReduced.current
    val boundsTransform = remember(motionReduced) { ravenAdaptiveBoundsTransform(motionReduced) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val availableWidthDp = resolveListDetailAvailableWidthDp(
            hasBoundedWidth = constraints.hasBoundedWidth,
            maxWidthDp = maxWidth.value,
            fallbackWindowWidthDp = fallbackWindowWidthDp,
        )
        val expanded = resolveListDetailExpanded(availableWidthDp)
        val paneWidthDp = resolveListDetailPaneWidthDp(availableWidthDp)
        val layoutBoost = rememberRavenMotionBoost(trigger = expanded to paneWidthDp)
        RavenListDetailPaneRow(
            expanded = expanded,
            paneWidthDp = paneWidthDp,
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
                    val resolvedWidth = paneWidthDp.coerceAtLeast(RAVEN_LIST_PANE_COMPACT_DP).dp
                    Box(
                        modifier = Modifier
                            .width(resolvedWidth)
                            .fillMaxHeight()
                            .animateBounds(lookaheadScope = this@LookaheadScope, boundsTransform = boundsTransform)
                            .background(colors.surface1),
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

@Composable
fun RavenListDetailItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motionReduced = LocalMotionReduced.current
    val emphasisState = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyStandardEasing,
            )
        },
        label = "ravenListDetailItemEmphasis",
    )
    val labelStyle = rememberRavenEmphasisTextStyle(
        baseStyle = MaterialTheme.typography.labelLarge,
        emphasisProvider = { emphasisState.value },
        restWeight = FontWeight.Medium,
        emphasizedWeight = FontWeight.SemiBold,
    )
    val labelMaxLines = if (LocalDensity.current.fontScale >= 1.3f) Int.MAX_VALUE else 2
    RavenSecondaryButton(
        text = label,
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .semantics { this.selected = selected },
        variant = if (selected) RavenSecondaryButtonVariant.CrimsonTint else RavenSecondaryButtonVariant.Surface1,
        content = {
            Text(
                text = label,
                style = labelStyle,
                maxLines = labelMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        },
    )
}
