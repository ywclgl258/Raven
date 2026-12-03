package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular

internal val SegmentInset = 3.dp
internal val SegmentInnerShape = RoundedCornerShape(9.dp)

/**
 * Sliding segmented tab control for primary mode switches, with a scrollable track on narrow
 * layouts, dual-spring elastic crimson underline, LTPO high frame-rate voting aligned with
 * [RavenAdaptiveScaffold], variable-font weight emphasis, and dynamic horizontal edge fade
 * respecting [LocalReduceTransparency].
 */
@Composable
fun <T> RavenSegmentedTabs(
    items: List<T>,
    selectedItem: T,
    labelProvider: (T) -> String,
    onItemSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return

    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val density = LocalDensity.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val selectedIndex = items.indexOf(selectedItem).coerceAtLeast(0)
    val tabMotionBoost = rememberRavenMotionBoost(trigger = selectedIndex)
    val indicatorIndexState = rememberSegmentIndicatorState(selectedIndex, motionReduced)
    val scroll = rememberScrollState()

    val trackBorderBrush = remember(colors.hairline, colors.lightRimTop, colors.lightRimBottom, reduceTransparency) {
        if (reduceTransparency) {
            Brush.verticalGradient(colors = listOf(colors.outlineSubtle, colors.outlineSubtle))
        } else {
            Brush.verticalGradient(colors = listOf(colors.hairline, colors.lightRimBottom))
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(if (reduceTransparency) colors.surface1 else colors.surface1.copy(alpha = 0.94f))
            .border(0.5.dp, trackBorderBrush, RavenShapes.ControlShape),
    ) {
        val viewportPx = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
        val minimumSegmentPx = with(density) { (84.dp * fontScale).roundToPx() }
        // Floor the fitting width so a fully visible row does not start a scroll and consume the next tap.
        val segmentPx = maxOf(viewportPx / items.size, minimumSegmentPx)
        val measuredSegmentWidth = with(density) { segmentPx.toDp() }
        RevealSelectedSegment(scroll, selectedIndex, segmentPx, viewportPx, motionReduced)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .ravenHorizontalEdgeFade(scrollState = scroll, maxFadeWidth = 24.dp),
        ) {
            Box(Modifier.horizontalScroll(scroll).width(measuredSegmentWidth * items.size)) {
                Box(Modifier.matchParentSize()) {
                    RavenSegmentedTabIndicator(
                        segmentWidth = measuredSegmentWidth,
                        itemCount = items.size,
                        selectedIndex = selectedIndex,
                        direction = direction,
                        motionReduced = motionReduced,
                        reduceTransparency = reduceTransparency,
                        tabMotionBoost = tabMotionBoost,
                        indicatorIndexState = indicatorIndexState,
                    )
                }
                Row(modifier = Modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                    items.forEachIndexed { index, item ->
                        val selected = index == selectedIndex
                        RavenSegmentedTabItem(
                            label = labelProvider(item),
                            selected = selected,
                            segmentWidth = measuredSegmentWidth,
                            motionReduced = motionReduced,
                            onClick = {
                                feedback.perform(if (selected) RavenFeedbackEffect.TAP else RavenFeedbackEffect.TAB_SWITCH)
                                onItemSelected(item)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberSegmentIndicatorState(selectedIndex: Int, motionReduced: Boolean): State<Float> =
    animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (motionReduced) snap() else spring(
            dampingRatio = 0.92f,
            stiffness = 560f,
            visibilityThreshold = 0.001f,
        ),
        label = "ravenSegmentedTabsIndicator",
    )

@Composable
private fun RevealSelectedSegment(
    scroll: ScrollState,
    selectedIndex: Int,
    segmentPx: Int,
    viewportPx: Int,
    motionReduced: Boolean,
) {
    if (viewportPx == 0) return
    LaunchedEffect(selectedIndex, segmentPx, viewportPx, motionReduced) {
        val start = selectedIndex * segmentPx
        val end = start + segmentPx
        val target = scroll.value.coerceIn((end - viewportPx).coerceIn(0, start), start)
        if (target == scroll.value) return@LaunchedEffect
        if (motionReduced) scroll.scrollTo(target)
        else scroll.animateScrollTo(target, tween(RavenMotion.TAB_TRANSITION_DURATION_MS))
    }
}

@Composable
private fun RavenSegmentedTabItem(
    label: String,
    selected: Boolean,
    segmentWidth: Dp,
    motionReduced: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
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
        label = "ravenSegmentLabel",
    )
    val labelStyle = MaterialTheme.typography.labelLarge.tabular().copy(
        textAlign = TextAlign.Center,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
    )

    Box(
        modifier = Modifier
            .width(segmentWidth)
            .heightIn(min = 48.dp)
            .padding(SegmentInset)
            .clip(SegmentInnerShape)
            .then(
                if (isFocused) {
                    Modifier.border(1.25.dp, colors.crimson.copy(alpha = 0.85f), SegmentInnerShape)
                } else {
                    Modifier
                },
            )
            .ravenSpringPress(interactionSource = interactionSource)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = labelStyle,
            color = { lerp(colors.inkSecondary, colors.inkPrimary, emphasisState.value) },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
