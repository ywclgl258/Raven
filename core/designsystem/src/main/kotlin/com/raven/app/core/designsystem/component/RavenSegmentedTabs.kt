package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.rememberRavenEmphasisTextStyle
import com.raven.app.core.designsystem.theme.tabular
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private val SegmentInset = 3.dp
private val SegmentInnerShape = RoundedCornerShape(9.dp)
private val UnderlineBaseWidth = 18.dp
private val UnderlineHeight = 2.5.dp
private val UnderlineBottomOffset = 7.dp
private val UnderlineGlowExtraHorizontal = 5.dp
private val UnderlineGlowHeight = 6.dp
private val UnderlineGlowBottomOffset = 5.dp

private val LeadingUnderlineSpring = spring(
    dampingRatio = 0.72f,
    stiffness = 620f,
    visibilityThreshold = 0.001f,
)

private val TrailingUnderlineSpring = spring(
    dampingRatio = 0.88f,
    stiffness = 320f,
    visibilityThreshold = 0.001f,
)

internal fun segmentIndicatorTranslation(animatedIndex: Float, count: Int, segmentWidthPx: Float): Float {
    if (count <= 0 || !segmentWidthPx.isFinite() || segmentWidthPx <= 0f || !animatedIndex.isFinite()) return 0f
    return segmentWidthPx * animatedIndex.coerceIn(0f, (count - 1).toFloat())
}

@Immutable
internal data class SpringUnderlineBounds(
    val leftPx: Float,
    val rightPx: Float,
) {
    val widthPx: Float get() = (rightPx - leftPx).coerceAtLeast(0f)
    val isValid: Boolean get() = leftPx.isFinite() && rightPx.isFinite() && rightPx > leftPx
}

/**
 * Resolves the physical horizontal `[leftPx, rightPx]` bounds of the dual-spring underline inside
 * a track of width `count * segmentWidthPx`.
 *
 * When resting (`leadingIndex == trailingIndex`), the indicator stays centered at [baseBarWidthPx].
 * During transitions, the faster leading spring arrives ahead of the softer trailing spring so the
 * underline stretches toward the target tab and contracts smoothly on arrival.
 */
internal fun resolveSpringUnderlineBounds(
    leadingIndex: Float,
    trailingIndex: Float,
    count: Int,
    segmentWidthPx: Float,
    baseBarWidthPx: Float,
    isRtl: Boolean = false,
): SpringUnderlineBounds {
    if (
        count <= 0 ||
        !segmentWidthPx.isFinite() || segmentWidthPx <= 0f ||
        !baseBarWidthPx.isFinite() || baseBarWidthPx <= 0f ||
        !leadingIndex.isFinite() || !trailingIndex.isFinite()
    ) {
        return SpringUnderlineBounds(0f, 0f)
    }
    val maxIndex = (count - 1).toFloat()
    val clampedLeading = leadingIndex.coerceIn(0f, maxIndex)
    val clampedTrailing = trailingIndex.coerceIn(0f, maxIndex)
    val minIndex = minOf(clampedLeading, clampedTrailing)
    val maxSpanIndex = maxOf(clampedLeading, clampedTrailing)
    val totalWidth = count * segmentWidthPx
    val halfBar = baseBarWidthPx.coerceAtMost(segmentWidthPx) * 0.5f
    val logicalStart = (minIndex * segmentWidthPx + segmentWidthPx * 0.5f - halfBar).coerceIn(0f, totalWidth)
    val logicalEnd = (maxSpanIndex * segmentWidthPx + segmentWidthPx * 0.5f + halfBar).coerceIn(logicalStart, totalWidth)
    return if (isRtl) {
        SpringUnderlineBounds(
            leftPx = (totalWidth - logicalEnd).coerceIn(0f, totalWidth),
            rightPx = (totalWidth - logicalStart).coerceIn(0f, totalWidth),
        )
    } else {
        SpringUnderlineBounds(
            leftPx = logicalStart,
            rightPx = logicalEnd,
        )
    }
}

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
    val underlineStartAnim = remember { Animatable(selectedIndex.toFloat()) }
    val underlineEndAnim = remember { Animatable(selectedIndex.toFloat()) }
    LaunchedEffect(selectedIndex, motionReduced) {
        val target = selectedIndex.toFloat()
        if (motionReduced) {
            underlineStartAnim.snapTo(target)
            underlineEndAnim.snapTo(target)
            return@LaunchedEffect
        }
        if (underlineStartAnim.value == target && underlineEndAnim.value == target) {
            return@LaunchedEffect
        }
        val currentMidpoint = (underlineStartAnim.value + underlineEndAnim.value) * 0.5f
        val movingForward = target >= currentMidpoint
        val startSpec = if (movingForward) TrailingUnderlineSpring else LeadingUnderlineSpring
        val endSpec = if (movingForward) LeadingUnderlineSpring else TrailingUnderlineSpring
        coroutineScope {
            launch { underlineStartAnim.animateTo(targetValue = target, animationSpec = startSpec) }
            launch { underlineEndAnim.animateTo(targetValue = target, animationSpec = endSpec) }
        }
    }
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
                    RavenSegmentedTabUnderline(
                        itemCount = items.size,
                        selectedIndex = selectedIndex,
                        motionReduced = motionReduced,
                        reduceTransparency = reduceTransparency,
                        startEdgeAnim = underlineStartAnim,
                        endEdgeAnim = underlineEndAnim,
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
    )
}

@Composable
private fun BoxScope.RavenSegmentedTabUnderline(
    itemCount: Int,
    selectedIndex: Int,
    motionReduced: Boolean,
    reduceTransparency: Boolean,
    startEdgeAnim: Animatable<Float, AnimationVector1D>,
    endEdgeAnim: Animatable<Float, AnimationVector1D>,
) {
    val colors = LocalRavenColors.current
    // Isolated in this leaf composable so start/stop transitions never recompose tab labels.
    val isUnderlineAnimating = !motionReduced && (startEdgeAnim.isRunning || endEdgeAnim.isRunning)
    Box(
        modifier = Modifier
            .matchParentSize()
            .ravenMotionFrameRate(active = isUnderlineAnimating)
            .drawBehind {
                if (itemCount <= 0 || size.width <= 0f || size.height <= 0f) return@drawBehind
                val segmentWidthPx = size.width / itemCount.toFloat()
                val leadingIndex = if (motionReduced) selectedIndex.toFloat() else endEdgeAnim.value
                val trailingIndex = if (motionReduced) selectedIndex.toFloat() else startEdgeAnim.value
                val bounds = resolveSpringUnderlineBounds(
                    leadingIndex = leadingIndex,
                    trailingIndex = trailingIndex,
                    count = itemCount,
                    segmentWidthPx = segmentWidthPx,
                    baseBarWidthPx = UnderlineBaseWidth.toPx(),
                    isRtl = layoutDirection == LayoutDirection.Rtl,
                )
                if (!bounds.isValid) return@drawBehind

                if (!reduceTransparency) {
                    val glowExtraPx = UnderlineGlowExtraHorizontal.toPx()
                    val glowHeightPx = UnderlineGlowHeight.toPx()
                    val glowLeft = (bounds.leftPx - glowExtraPx).coerceAtLeast(0f)
                    val glowRight = (bounds.rightPx + glowExtraPx).coerceAtMost(size.width)
                    val glowWidth = (glowRight - glowLeft).coerceAtLeast(0f)
                    if (glowWidth > 0f) {
                        val glowTop = (size.height - UnderlineGlowBottomOffset.toPx() - glowHeightPx).coerceAtLeast(0f)
                        val glowRadius = CornerRadius(glowHeightPx * 0.5f, glowHeightPx * 0.5f)
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, colors.accentGlow, Color.Transparent),
                                startX = glowLeft,
                                endX = glowRight,
                            ),
                            topLeft = Offset(x = glowLeft, y = glowTop),
                            size = Size(width = glowWidth, height = glowHeightPx),
                            cornerRadius = glowRadius,
                        )
                    }
                }

                val barHeightPx = UnderlineHeight.toPx()
                val barTop = (size.height - UnderlineBottomOffset.toPx() - barHeightPx).coerceAtLeast(0f)
                val barRadius = CornerRadius(barHeightPx * 0.5f, barHeightPx * 0.5f)
                drawRoundRect(
                    color = colors.crimson,
                    topLeft = Offset(x = bounds.leftPx, y = barTop),
                    size = Size(width = bounds.widthPx, height = barHeightPx),
                    cornerRadius = barRadius,
                )
            },
    )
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
            .ravenSpringPress(interactionSource = interactionSource)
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
