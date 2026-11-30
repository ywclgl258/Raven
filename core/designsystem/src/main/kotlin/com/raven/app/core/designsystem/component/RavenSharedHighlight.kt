package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import kotlin.math.abs

/*
 * 共享滑块微交互原语（参考 animate-ui 的 Highlight primitive）：
 * 在一组同级选项（如筛选行、分段胶囊）底层绘制一枚共享高亮背板。
 *
 * 关键设计：对“相对目标的位移与尺寸差值 (delta)”做弹簧动画，而不是对绝对坐标做动画。
 * - 列表横向滚动时 delta == 0，背板与选中项像素级同步，零拖尾；
 * - 切换选中项时背板从旧项（或飞行中的当前视觉位置）平滑弹簧滑向新项；
 * - 仅在弹簧运行期间投票 FrameRateCategory.High，静止时零开销。
 */

/** Axis-aligned rectangle inside the highlight container's coordinate space (pixels). */
@Immutable
internal data class HighlightRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val isValid: Boolean
        get() = left.isFinite() && top.isFinite() &&
            width.isFinite() && height.isFinite() &&
            width > 0f && height > 0f

    fun nearlyEquals(other: HighlightRect, epsilonPx: Float = HIGHLIGHT_BOUNDS_EPSILON_PX): Boolean =
        abs(left - other.left) <= epsilonPx &&
            abs(top - other.top) <= epsilonPx &&
            abs(width - other.width) <= epsilonPx &&
            abs(height - other.height) <= epsilonPx
}

private const val HIGHLIGHT_BOUNDS_EPSILON_PX: Float = 0.25f

/** Offset and size difference `(from - to)` animated down to zero by a single spring. */
@Immutable
internal data class HighlightDelta(
    val dx: Float,
    val dy: Float,
    val dw: Float,
    val dh: Float,
) {
    companion object {
        val Zero = HighlightDelta(0f, 0f, 0f, 0f)
    }
}

internal fun computeHighlightDelta(from: HighlightRect, to: HighlightRect): HighlightDelta {
    if (!from.isValid || !to.isValid) return HighlightDelta.Zero
    return HighlightDelta(
        dx = from.left - to.left,
        dy = from.top - to.top,
        dw = from.width - to.width,
        dh = from.height - to.height,
    )
}

/**
 * Resolves the highlight rectangle for a given live [target], remaining [delta], and spring
 * [factor] (`1f` at departure, `0f` settled on [target]).
 */
internal fun resolveHighlightRect(
    target: HighlightRect,
    delta: HighlightDelta,
    factor: Float,
): HighlightRect {
    if (!target.isValid) return target
    val f = if (factor.isFinite()) factor else 0f
    return HighlightRect(
        left = target.left + delta.dx * f,
        top = target.top + delta.dy * f,
        width = (target.width + delta.dw * f).coerceAtLeast(0f),
        height = (target.height + delta.dh * f).coerceAtLeast(0f),
    )
}

private val SharedHighlightSpring = spring(
    dampingRatio = 0.84f,
    stiffness = 480f,
    visibilityThreshold = 0.0005f,
)

/**
 * Coordinates item bounds and the spring-driven highlight slide inside [RavenHighlightContainer].
 */
@Stable
class RavenHighlightState {
    internal var containerCoords: LayoutCoordinates? = null
    private var lastContainerSize: IntSize? = null
    private val itemRects = HashMap<Any, HighlightRect>()

    /** Read in draw scope only so LazyRow scrolling never triggers recomposition. */
    internal var drawVersion by mutableIntStateOf(0)
        private set

    internal var activeKey: Any? = null
        private set
    private var hasBoundInitialKey = false

    private var lastKnownActiveRect: HighlightRect? = null
    internal var activeDelta: HighlightDelta = HighlightDelta.Zero
        private set
    internal val deltaFactor = Animatable(0f)

    /** True while the highlight pill is actively gliding to a new item. */
    var isAnimating by mutableStateOf(false)
        private set

    internal fun bindInitialKey(key: Any?) {
        if (!hasBoundInitialKey) {
            hasBoundInitialKey = true
            activeKey = key
        }
    }

    /** True when the active item has reported valid bounds and is drawn by the shared pill. */
    internal fun hasBoundsFor(key: Any?): Boolean = key != null && itemRects[key]?.isValid == true

    internal fun currentDrawRect(): HighlightRect? {
        val key = activeKey ?: return null
        val target = itemRects[key]?.takeIf { it.isValid } ?: return null
        val resolved = resolveHighlightRect(target, activeDelta, deltaFactor.value)
        if (resolved.isValid) lastKnownActiveRect = resolved
        return resolved.takeIf { it.isValid }
    }

    internal fun updateContainerCoords(coords: LayoutCoordinates) {
        containerCoords = coords
        recordContainerSize(coords.size)
    }

    internal fun recordContainerSize(size: IntSize) {
        if (lastContainerSize != size) {
            lastContainerSize = size
            if (hasBoundsFor(activeKey)) {
                drawVersion += 1
            }
        }
    }

    internal fun updateItemBounds(key: Any, childCoords: LayoutCoordinates) {
        val parent = containerCoords ?: return
        if (!parent.isAttached || !childCoords.isAttached) return
        val box = parent.localBoundingBoxOf(childCoords, clipBounds = false)
        recordItemBounds(key, HighlightRect(box.left, box.top, box.width, box.height))
    }

    internal fun recordItemBounds(key: Any, rect: HighlightRect) {
        if (!rect.isValid) return
        val prev = itemRects[key]
        if (prev == null || !prev.nearlyEquals(rect)) {
            itemRects[key] = rect
            if (key == activeKey) {
                if (!isAnimating) {
                    lastKnownActiveRect = rect
                }
                drawVersion += 1
            }
        }
    }

    internal fun removeItemBounds(key: Any) {
        if (itemRects.remove(key) != null && key == activeKey) {
            drawVersion += 1
        }
    }

    internal suspend fun select(newKey: Any?, motionReduced: Boolean) {
        val prevKey = activeKey
        if (prevKey == newKey) {
            if (motionReduced && deltaFactor.value != 0f) {
                activeDelta = HighlightDelta.Zero
                deltaFactor.snapTo(0f)
                isAnimating = false
                drawVersion += 1
            }
            return
        }
        val departure = currentDrawRect() ?: lastKnownActiveRect
        activeKey = newKey
        val arrival = newKey?.let { itemRects[it] }?.takeIf { it.isValid }

        if (motionReduced || departure == null || arrival == null) {
            activeDelta = HighlightDelta.Zero
            deltaFactor.snapTo(0f)
            lastKnownActiveRect = arrival
            isAnimating = false
            drawVersion += 1
            return
        }

        activeDelta = computeHighlightDelta(from = departure, to = arrival)
        isAnimating = true
        drawVersion += 1
        try {
            deltaFactor.snapTo(1f)
            deltaFactor.animateTo(targetValue = 0f, animationSpec = SharedHighlightSpring)
            // Only clear delta on natural completion; on cancellation the next select()
            // reads currentDrawRect() to hand off seamlessly from the mid-flight position.
            activeDelta = HighlightDelta.Zero
            lastKnownActiveRect = newKey.let { itemRects[it] }?.takeIf { it.isValid }
        } finally {
            isAnimating = false
            drawVersion += 1
        }
    }
}

/** Remembers a [RavenHighlightState] for coordinating a shared gliding highlight pill. */
@Composable
fun rememberRavenHighlightState(): RavenHighlightState = remember { RavenHighlightState() }

/**
 * Registers this composable's visual bounds under [key] inside an enclosing [RavenHighlightContainer].
 * Automatically unregisters when the item leaves composition (e.g., scrolled out of a `LazyRow`).
 */
@Composable
fun Modifier.ravenHighlightTarget(
    state: RavenHighlightState?,
    key: Any?,
): Modifier {
    if (state == null || key == null) return this
    DisposableEffect(state, key) {
        onDispose { state.removeItemBounds(key) }
    }
    return this.onPlaced { coords ->
        state.updateItemBounds(key, coords)
    }
}

/**
 * Container that draws a shared spring-gliding highlight surface behind whichever child registered
 * with [ravenHighlightTarget] matches [activeKey] (animate-ui "Highlight" primitive).
 */
@Composable
fun RavenHighlightContainer(
    activeKey: Any?,
    modifier: Modifier = Modifier,
    state: RavenHighlightState = rememberRavenHighlightState(),
    shape: Shape = RavenShapes.PillShape,
    containerColor: Color = LocalRavenColors.current.primaryCtaContainer,
    borderColor: Color = Color.Transparent,
    borderWidth: Dp = 0.dp,
    content: @Composable BoxScope.(RavenHighlightState) -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    state.bindInitialKey(activeKey)
    LaunchedEffect(activeKey, motionReduced) {
        state.select(activeKey, motionReduced)
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .onPlaced { coords -> state.updateContainerCoords(coords) }
            .ravenMotionFrameRate(active = state.isAnimating)
            .drawBehind {
                // Observe layout/selection changes strictly in draw scope.
                @Suppress("UNUSED_VARIABLE")
                val version = state.drawVersion
                val rect = state.currentDrawRect() ?: return@drawBehind
                val outlineSize = Size(rect.width, rect.height)
                translate(left = rect.left, top = rect.top) {
                    if (shape == RavenShapes.PillShape) {
                        val radius = CornerRadius(rect.height * 0.5f, rect.height * 0.5f)
                        drawRoundRect(
                            color = containerColor,
                            topLeft = Offset.Zero,
                            size = outlineSize,
                            cornerRadius = radius,
                        )
                        if (borderColor != Color.Transparent && borderWidth > 0.dp) {
                            drawRoundRect(
                                color = borderColor,
                                topLeft = Offset.Zero,
                                size = outlineSize,
                                cornerRadius = radius,
                                style = Stroke(width = borderWidth.toPx()),
                            )
                        }
                    } else {
                        val outline: Outline = shape.createOutline(outlineSize, layoutDirection, this)
                        drawOutline(outline = outline, color = containerColor)
                        if (borderColor != Color.Transparent && borderWidth > 0.dp) {
                            drawOutline(
                                outline = outline,
                                color = borderColor,
                                style = Stroke(width = borderWidth.toPx()),
                            )
                        }
                    }
                }
            },
    ) {
        content(state)
    }
}
