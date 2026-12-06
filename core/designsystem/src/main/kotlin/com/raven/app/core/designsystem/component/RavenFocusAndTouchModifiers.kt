package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.TouchBoundsExpansion
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

internal val RAVEN_FOCUS_RING_STROKE_WIDTH: Dp = 1.25.dp
internal val RAVEN_FOCUS_RING_OFFSET: Dp = 2.dp

/**
 * Draws the global Raven v3.1 keyboard focus ring (`1.25dp` [com.raven.app.core.designsystem.theme.RavenExtendedColors.focusRing]
 * offset `2dp` outside the composable bounds). Callers should pair this with a 6% container highlight
 * for dual-channel focus visibility.
 */
fun Modifier.ravenFocusRing(
    focused: Boolean,
    shape: Shape = RavenShapes.ButtonShape,
    enabled: Boolean = true,
): Modifier = this then RavenFocusRingElement(focused = focused, shape = shape, enabled = enabled)

private data class RavenFocusRingElement(
    val focused: Boolean,
    val shape: Shape,
    val enabled: Boolean,
) : ModifierNodeElement<RavenFocusRingNode>() {
    override fun create(): RavenFocusRingNode = RavenFocusRingNode(focused, shape, enabled)

    override fun update(node: RavenFocusRingNode) {
        if (node.focused != focused || node.shape != shape || node.enabled != enabled) {
            node.focused = focused
            node.shape = shape
            node.enabled = enabled
            node.invalidateDraw()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "ravenFocusRing"
        properties["focused"] = focused
        properties["shape"] = shape
        properties["enabled"] = enabled
    }
}

private class RavenFocusRingNode(
    var focused: Boolean,
    var shape: Shape,
    var enabled: Boolean,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    override fun ContentDrawScope.draw() {
        drawContent()
        if (!focused || !enabled) return
        val ringColor = currentValueOf(LocalRavenColors).focusRing
        val offsetPx = RAVEN_FOCUS_RING_OFFSET.toPx()
        val strokePx = RAVEN_FOCUS_RING_STROKE_WIDTH.toPx()
        val expandedSize = Size(size.width + offsetPx * 2f, size.height + offsetPx * 2f)
        val outline = shape.createOutline(expandedSize, layoutDirection, this)
        translate(left = -offsetPx, top = -offsetPx) {
            drawOutline(
                outline = outline,
                color = ringColor,
                style = Stroke(width = strokePx),
            )
        }
    }
}

internal fun computeTouchTargetExpansionPx(
    measuredWidthPx: Int,
    measuredHeightPx: Int,
    minSizePx: Int,
    expandHorizontally: Boolean,
    expandVertically: Boolean,
): Pair<Int, Int> {
    if (minSizePx <= 0) return 0 to 0
    val padX = if (expandHorizontally) ((minSizePx - measuredWidthPx + 1) / 2).coerceAtLeast(0) else 0
    val padY = if (expandVertically) ((minSizePx - measuredHeightPx + 1) / 2).coerceAtLeast(0) else 0
    return padX to padY
}

/**
 * Layout-neutral touch target modifier that expands pointer hit bounds to at least [minSize]
 * along the enabled axes without inflating parent layout size. Ideal for compact controls,
 * chips, and dense badges.
 */
fun Modifier.ravenTouchTarget(
    minSize: Dp = 48.dp,
    expandHorizontally: Boolean = true,
    expandVertically: Boolean = true,
): Modifier = this then RavenTouchTargetElement(minSize, expandHorizontally, expandVertically)

private data class RavenTouchTargetElement(
    val minSize: Dp,
    val expandHorizontally: Boolean,
    val expandVertically: Boolean,
) : ModifierNodeElement<RavenTouchTargetNode>() {
    override fun create(): RavenTouchTargetNode =
        RavenTouchTargetNode(minSize, expandHorizontally, expandVertically)

    override fun update(node: RavenTouchTargetNode) {
        node.minSize = minSize
        node.expandHorizontally = expandHorizontally
        node.expandVertically = expandVertically
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "ravenTouchTarget"
        properties["minSize"] = minSize
        properties["expandHorizontally"] = expandHorizontally
        properties["expandVertically"] = expandVertically
    }
}

private class RavenTouchTargetNode(
    var minSize: Dp,
    var expandHorizontally: Boolean,
    var expandVertically: Boolean,
) : Modifier.Node(), LayoutAwareModifierNode, PointerInputModifierNode {
    private var measuredSize: IntSize = IntSize.Zero

    override fun onRemeasured(size: IntSize) {
        measuredSize = size
    }

    override val touchBoundsExpansion: TouchBoundsExpansion
        get() {
            val minPx = with(requireDensity()) { minSize.roundToPx() }
            val (padX, padY) = computeTouchTargetExpansionPx(
                measuredWidthPx = measuredSize.width,
                measuredHeightPx = measuredSize.height,
                minSizePx = minPx,
                expandHorizontally = expandHorizontally,
                expandVertically = expandVertically,
            )
            return if (padX == 0 && padY == 0) {
                TouchBoundsExpansion.None
            } else {
                TouchBoundsExpansion(start = padX, top = padY, end = padX, bottom = padY)
            }
        }

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) = Unit

    override fun onCancelPointerInput() = Unit
}

/**
 * Remembers the button's idle measured width and enforces it as a minimum width while [loading]
 * is true so replacing an icon/label with a spinner never causes layout jump.
 */
@Composable
internal fun rememberLockedLoadingWidthModifier(loading: Boolean): Modifier {
    val density = LocalDensity.current
    var lockedWidthPx by remember { mutableIntStateOf(0) }
    val minWidthModifier = if (loading && lockedWidthPx > 0) {
        Modifier.widthIn(min = with(density) { lockedWidthPx.toDp() })
    } else {
        Modifier
    }
    return Modifier
        .onSizeChanged { if (!loading && it.width > 0) lockedWidthPx = it.width }
        .then(minWidthModifier)
}
