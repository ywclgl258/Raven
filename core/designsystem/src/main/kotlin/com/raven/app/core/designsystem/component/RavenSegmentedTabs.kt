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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.rememberRavenEmphasisTextStyle
import com.raven.app.core.designsystem.theme.tabular

private val SegmentInset = 3.dp
private val SegmentInnerShape = RoundedCornerShape(9.dp)

internal fun segmentIndicatorTranslation(animatedIndex: Float, count: Int, segmentWidthPx: Float): Float {
    if (count <= 0 || !segmentWidthPx.isFinite() || segmentWidthPx <= 0f || !animatedIndex.isFinite()) return 0f
    return segmentWidthPx * animatedIndex.coerceIn(0f, (count - 1).toFloat())
}

/**
 * Sliding segmented tab control for primary mode switches, with a scrollable track on narrow
 * layouts, LTPO high frame-rate voting aligned with [RavenAdaptiveScaffold], variable-font weight
 * emphasis, and Edge-to-Edge scroll feathers that respect [LocalReduceTransparency].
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
    val indicatorIndexState = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (motionReduced) {
            snap()
        } else {
            spring(
                dampingRatio = 0.92f,
                stiffness = 560f,
                visibilityThreshold = 0.001f,
            )
        },
        label = "ravenSegmentedTabsIndicator",
    )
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
        val segmentWidth = maxOf(maxWidth / items.size, 84.dp * density.fontScale)
        val segmentPx = with(density) { segmentWidth.roundToPx() }
        val viewportPx = with(density) { maxWidth.roundToPx() }
        // Use the same rounded segment width for the row, the indicator and scroll positioning.
        val measuredSegmentWidth = with(density) { segmentPx.toDp() }

        LaunchedEffect(selectedIndex, segmentPx, viewportPx, motionReduced) {
            val start = selectedIndex * segmentPx
            val end = start + segmentPx
            val target = scroll.value.coerceIn((end - viewportPx).coerceAtLeast(0).coerceAtMost(start), start)
            if (target != scroll.value) {
                if (motionReduced) scroll.scrollTo(target)
                else scroll.animateScrollTo(target, tween(RavenMotion.TAB_TRANSITION_DURATION_MS))
            }
        }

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

        if (shouldRenderEdgeToEdgeFeather(reduceTransparency = reduceTransparency)) {
            RavenSegmentedTabsScrollFeathers(
                scroll = scroll,
                surfaceColor = colors.surface1,
            )
        }
    }
}

@Composable
private fun BoxScope.RavenSegmentedTabIndicator(
    segmentWidth: Dp,
    itemCount: Int,
    selectedIndex: Int,
    direction: Float,
    motionReduced: Boolean,
    reduceTransparency: Boolean,
    tabMotionBoost: Boolean,
    indicatorIndexState: State<Float>,
) {
    val colors = LocalRavenColors.current
    val indicatorBgBrush = remember(colors.surface3, colors.surface2, reduceTransparency) {
        if (reduceTransparency) {
            Brush.verticalGradient(colors = listOf(colors.surface3, colors.surface3))
        } else {
            Brush.verticalGradient(colors = listOf(colors.surface3, colors.surface2))
        }
    }
    val indicatorRimBrush = remember(colors.lightRimTop, colors.lightRimBottom, reduceTransparency) {
        if (reduceTransparency) {
            Brush.verticalGradient(colors = listOf(colors.outlineSubtle, colors.outlineSubtle))
        } else {
            Brush.verticalGradient(colors = listOf(colors.lightRimTop, colors.lightRimBottom))
        }
    }
    Box(
        modifier = Modifier
            .align(Alignment.CenterStart)
            .width(segmentWidth)
            .fillMaxHeight()
            .ravenMotionFrameRate(active = tabMotionBoost, withLayer = false)
            .graphicsLayer {
                val index = if (motionReduced) selectedIndex.toFloat() else indicatorIndexState.value
                translationX = direction * segmentIndicatorTranslation(index, itemCount, size.width)
            }
            .padding(SegmentInset)
            .clip(SegmentInnerShape)
            .background(indicatorBgBrush)
            .border(0.5.dp, indicatorRimBrush, SegmentInnerShape),
    ) {
        if (!reduceTransparency) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
                    .width(28.dp)
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, colors.accentGlow, Color.Transparent),
                        ),
                    ),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 4.dp)
                .width(18.dp)
                .height(2.5.dp)
                .clip(CircleShape)
                .background(colors.crimson),
        )
    }
}

@Composable
private fun BoxScope.RavenSegmentedTabsScrollFeathers(
    scroll: ScrollState,
    surfaceColor: Color,
) {
    val startFade = remember(surfaceColor) {
        Brush.horizontalGradient(colors = listOf(surfaceColor, Color.Transparent))
    }
    val endFade = remember(surfaceColor) {
        Brush.horizontalGradient(colors = listOf(Color.Transparent, surfaceColor))
    }
    if (scroll.canScrollBackward) {
        Box(modifier = Modifier.matchParentSize()) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(16.dp)
                    .fillMaxHeight()
                    .background(startFade),
            )
        }
    }
    if (scroll.canScrollForward) {
        Box(modifier = Modifier.matchParentSize()) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(16.dp)
                    .fillMaxHeight()
                    .background(endFade),
            )
        }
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
    val baseLabelStyle = MaterialTheme.typography.labelLarge.tabular().copy(
        textAlign = TextAlign.Center,
    )
    val resolvedLabelStyle = rememberRavenEmphasisTextStyle(
        baseStyle = baseLabelStyle,
        emphasisProvider = { emphasisState.value },
        restWeight = FontWeight.Medium,
        emphasizedWeight = FontWeight.SemiBold,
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
            .ravenInteractiveLight(
                interactionSource = interactionSource,
                shape = SegmentInnerShape,
                glowColor = colors.interactiveGlow,
            )
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(start = 4.dp, end = 4.dp, top = 7.dp, bottom = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = resolvedLabelStyle,
            color = { lerp(colors.inkSecondary, colors.inkPrimary, emphasisState.value) },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
