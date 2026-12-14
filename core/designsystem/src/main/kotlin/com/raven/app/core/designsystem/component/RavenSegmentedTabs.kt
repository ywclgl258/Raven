package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular

/** Equal-width mode tabs with a sliding selection, focus auto-scroll, and a scrollable track. */
@Composable
fun <T> RavenSegmentedTabs(
    items: List<T>,
    selectedItem: T,
    labelProvider: (T) -> String,
    onItemSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    itemModifier: (T) -> Modifier = { Modifier },
) {
    if (items.isEmpty()) return

    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val density = LocalDensity.current
    val minSegmentHeight = if (density.fontScale >= 2.0f && items.size >= 4) 56.dp else 48.dp
    val trackBorderBrush = remember(colors.hairline, colors.lightRimBottom, colors.outlineSubtle, reduceTransparency) {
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
        val canUseCompactWidth = items.size == 2 || (items.size >= 5 && density.fontScale <= 1.15f)
        val minimumWidth = if (canUseCompactWidth) 68.dp else 84.dp
        val minimumSegmentPx = with(density) { (minimumWidth * fontScale).roundToPx() }
        val segmentPx = maxOf(viewportPx / items.size, minimumSegmentPx)
        RavenSegmentedTabTrack(
            items = items,
            selectedIndex = items.indexOf(selectedItem).coerceAtLeast(0),
            segmentPx = segmentPx,
            viewportPx = viewportPx,
            minSegmentHeight = minSegmentHeight,
            labelProvider = labelProvider,
            onItemSelected = onItemSelected,
            itemModifier = itemModifier,
        )
    }
}

@Composable
private fun <T> RavenSegmentedTabTrack(
    items: List<T>,
    selectedIndex: Int,
    segmentPx: Int,
    viewportPx: Int,
    minSegmentHeight: Dp,
    labelProvider: (T) -> String,
    onItemSelected: (T) -> Unit,
    itemModifier: (T) -> Modifier,
) {
    val feedback = LocalRavenFeedback.current
    val motionReduced = LocalMotionReduced.current
    val scroll = rememberScrollState()
    val segmentWidth = with(LocalDensity.current) { segmentPx.toDp() }
    var focusedIndex by remember(items.size) { mutableIntStateOf(-1) }
    val targetIndex = if (focusedIndex in items.indices) focusedIndex else selectedIndex

    LaunchedEffect(selectedIndex) { focusedIndex = -1 }
    LaunchedEffect(targetIndex, segmentPx, viewportPx, motionReduced) {
        if (viewportPx == 0) return@LaunchedEffect
        val start = targetIndex * segmentPx
        val end = start + segmentPx
        val target = scroll.value.coerceIn((end - viewportPx).coerceIn(0, start), start)
        if (target != scroll.value) {
            if (motionReduced) scroll.scrollTo(target)
            else scroll.animateScrollTo(target, tween(RavenMotion.TAB_TRANSITION_DURATION_MS))
        }
    }

    Box(Modifier.fillMaxWidth().ravenHorizontalEdgeFade(scrollState = scroll, maxFadeWidth = 24.dp)) {
        Box(Modifier.horizontalScroll(scroll).width(segmentWidth * items.size)) {
            Box(Modifier.matchParentSize()) {
                RavenSegmentedTabIndicator(segmentWidth, items.size, selectedIndex)
            }
            Row(modifier = Modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                items.forEachIndexed { index, item ->
                    val selected = index == selectedIndex
                    RavenSegmentedTabItem(
                        label = labelProvider(item),
                        selected = selected,
                        segmentWidth = segmentWidth,
                        minSegmentHeight = minSegmentHeight,
                        motionReduced = motionReduced,
                        onFocusedIndexChanged = { focused ->
                            if (focused) focusedIndex = index else if (focusedIndex == index) focusedIndex = -1
                        },
                        onClick = {
                            feedback.perform(if (selected) RavenFeedbackEffect.TAP else RavenFeedbackEffect.TAB_SWITCH)
                            onItemSelected(item)
                        },
                        modifier = itemModifier(item),
                    )
                }
            }
        }
    }
}

@Composable
private fun RavenSegmentedTabItem(
    label: String,
    selected: Boolean,
    segmentWidth: Dp,
    minSegmentHeight: Dp,
    motionReduced: Boolean,
    onFocusedIndexChanged: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    LaunchedEffect(isFocused) { onFocusedIndexChanged(isFocused) }

    val emphasisState = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyStandardEasing)
        },
        label = "ravenSegmentLabel",
    )
    val compact = segmentWidth < 84.dp * LocalDensity.current.fontScale
    val typography = MaterialTheme.typography
    val labelStyle = (if (compact) typography.labelMedium else typography.labelLarge).tabular().copy(
        textAlign = TextAlign.Center,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
    )

    Box(
        modifier = modifier
            .width(segmentWidth)
            .heightIn(min = minSegmentHeight)
            .ravenSpringPress(interactionSource = interactionSource)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(SegmentInset)
            .clip(SegmentInnerShape)
            .then(
                if (isFocused) {
                    Modifier.border(1.25.dp, colors.focusRing, SegmentInnerShape)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = if (compact) 4.dp else 10.dp, vertical = 8.dp),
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
