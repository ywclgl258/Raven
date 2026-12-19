package com.raven.app.core.designsystem.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalReduceTransparency

private const val EDGE_FADE_EPSILON: Float = 0.001f

/**
 * Computes the dynamic edge-fade intensity in `0f..1f` from [remainingPx] (scrollable overflow
 * remaining beyond a viewport edge) relative to [maxFadePx].
 *
 * Non-finite (`NaN` / `Infinity`) or non-positive inputs safely return `0f`.
 */
fun computeEdgeFadeFraction(remainingPx: Float, maxFadePx: Float): Float {
    if (!remainingPx.isFinite() || !maxFadePx.isFinite() || remainingPx <= 0f || maxFadePx <= 0f) {
        return 0f
    }
    return (remainingPx / maxFadePx).coerceIn(0f, 1f)
}

@Immutable
internal data class HorizontalEdgeFadeFractions(
    val left: Float,
    val right: Float,
) {
    companion object {
        val Zero = HorizontalEdgeFadeFractions(left = 0f, right = 0f)
    }
}

internal fun resolveScrollStateEdgeFadeFractions(
    scrollValue: Int,
    maxScrollValue: Int,
    maxFadePx: Float,
    isRtl: Boolean,
): HorizontalEdgeFadeFractions {
    if (
        maxScrollValue <= 0 ||
        maxScrollValue == Int.MAX_VALUE ||
        !maxFadePx.isFinite() ||
        maxFadePx <= 0f
    ) {
        return HorizontalEdgeFadeFractions.Zero
    }
    val clampedValue = scrollValue.coerceIn(0, maxScrollValue)
    val startFraction = computeEdgeFadeFraction(clampedValue.toFloat(), maxFadePx)
    val endFraction = computeEdgeFadeFraction((maxScrollValue - clampedValue).toFloat(), maxFadePx)
    return if (isRtl) {
        HorizontalEdgeFadeFractions(left = endFraction, right = startFraction)
    } else {
        HorizontalEdgeFadeFractions(left = startFraction, right = endFraction)
    }
}

internal fun resolveLazyListEdgeFadeFractions(
    firstVisibleIndex: Int,
    firstVisibleOffset: Int,
    lastVisibleIndex: Int,
    lastVisibleEndOffset: Int,
    totalItemsCount: Int,
    contentViewportEndOffset: Int,
    maxFadePx: Float,
    isRtl: Boolean,
    reverseLayout: Boolean = false,
): HorizontalEdgeFadeFractions {
    if (totalItemsCount <= 0 || !maxFadePx.isFinite() || maxFadePx <= 0f) {
        return HorizontalEdgeFadeFractions.Zero
    }
    val startRemainingPx = if (firstVisibleIndex <= 0) {
        (-firstVisibleOffset).coerceAtLeast(0).toFloat()
    } else {
        maxFadePx
    }
    val endRemainingPx = if (lastVisibleIndex >= totalItemsCount - 1) {
        (lastVisibleEndOffset - contentViewportEndOffset).coerceAtLeast(0).toFloat()
    } else {
        maxFadePx
    }
    val startFraction = computeEdgeFadeFraction(startRemainingPx, maxFadePx)
    val endFraction = computeEdgeFadeFraction(endRemainingPx, maxFadePx)
    return if (isRtl xor reverseLayout) {
        HorizontalEdgeFadeFractions(left = endFraction, right = startFraction)
    } else {
        HorizontalEdgeFadeFractions(left = startFraction, right = endFraction)
    }
}

private fun resolveLazyListEdgeFadeFractions(
    layoutInfo: LazyListLayoutInfo,
    maxFadePx: Float,
    isRtl: Boolean,
): HorizontalEdgeFadeFractions {
    val visibleItems = layoutInfo.visibleItemsInfo
    val totalItemsCount = layoutInfo.totalItemsCount
    if (totalItemsCount <= 0 || visibleItems.isEmpty()) {
        return HorizontalEdgeFadeFractions.Zero
    }
    val first = visibleItems.first()
    val last = visibleItems.last()
    val contentViewportEndOffset = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
    return resolveLazyListEdgeFadeFractions(
        firstVisibleIndex = first.index,
        firstVisibleOffset = first.offset,
        lastVisibleIndex = last.index,
        lastVisibleEndOffset = last.offset + last.size,
        totalItemsCount = totalItemsCount,
        contentViewportEndOffset = contentViewportEndOffset,
        maxFadePx = maxFadePx,
        isRtl = isRtl,
        reverseLayout = layoutInfo.reverseLayout,
    )
}

/**
 * Applies dynamic distance-attenuated horizontal edge fade via an offscreen `BlendMode.DstIn`
 * alpha mask driven by [scrollState].
 *
 * Scroll state is read strictly in the draw phase so scrolling never triggers recomposition.
 * When [enabled] is `false`, [maxFadeWidth] is non-positive, or [LocalReduceTransparency] is
 * enabled, no offscreen layer or fade mask is applied.
 */
@Composable
fun Modifier.ravenHorizontalEdgeFade(
    scrollState: ScrollState,
    maxFadeWidth: Dp = 36.dp,
    enabled: Boolean = true,
): Modifier {
    if (!enabled || maxFadeWidth <= 0.dp || LocalReduceTransparency.current) return this
    val hasOverflow by remember(scrollState) {
        derivedStateOf { scrollState.maxValue in 1 until Int.MAX_VALUE }
    }
    if (!hasOverflow) return this
    return this.ravenHorizontalEdgeFadeMask(maxFadeWidth = maxFadeWidth) { maxFadePx, layoutDirection ->
        resolveScrollStateEdgeFadeFractions(
            scrollValue = scrollState.value,
            maxScrollValue = scrollState.maxValue,
            maxFadePx = maxFadePx,
            isRtl = layoutDirection == LayoutDirection.Rtl,
        )
    }
}

/**
 * Applies dynamic distance-attenuated horizontal edge fade via an offscreen `BlendMode.DstIn`
 * alpha mask driven by [listState].
 *
 * Layout info is read strictly in the draw phase so scrolling never triggers recomposition.
 * When [enabled] is `false`, [maxFadeWidth] is non-positive, or [LocalReduceTransparency] is
 * enabled, no offscreen layer or fade mask is applied.
 */
@Composable
fun Modifier.ravenHorizontalEdgeFade(
    listState: LazyListState,
    maxFadeWidth: Dp = 36.dp,
    enabled: Boolean = true,
): Modifier {
    if (!enabled || maxFadeWidth <= 0.dp || LocalReduceTransparency.current) return this
    val hasOverflow by remember(listState) {
        derivedStateOf { listState.canScrollBackward || listState.canScrollForward }
    }
    if (!hasOverflow) return this
    return this.ravenHorizontalEdgeFadeMask(maxFadeWidth = maxFadeWidth) { maxFadePx, layoutDirection ->
        resolveLazyListEdgeFadeFractions(
            layoutInfo = listState.layoutInfo,
            maxFadePx = maxFadePx,
            isRtl = layoutDirection == LayoutDirection.Rtl,
        )
    }
}

private fun Modifier.ravenHorizontalEdgeFadeMask(
    maxFadeWidth: Dp,
    fractionsProvider: (maxFadePx: Float, layoutDirection: LayoutDirection) -> HorizontalEdgeFadeFractions,
): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val widthPx = size.width
        val heightPx = size.height
        if (widthPx <= 0f || heightPx <= 0f) return@drawWithContent
        val maxFadePx = minOf(maxFadeWidth.toPx(), widthPx * 0.5f)
        if (maxFadePx <= 0f) return@drawWithContent

        val fractions = fractionsProvider(maxFadePx, layoutDirection)
        if (fractions.left > EDGE_FADE_EPSILON) {
            val e = (1f - fractions.left).coerceIn(0f, 1f)
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Black.copy(alpha = e),
                    0.24f to Color.Black.copy(alpha = e + (1f - e) * 0.14f),
                    0.52f to Color.Black.copy(alpha = e + (1f - e) * 0.48f),
                    0.78f to Color.Black.copy(alpha = e + (1f - e) * 0.84f),
                    1.00f to Color.Black,
                    startX = 0f,
                    endX = maxFadePx,
                ),
                topLeft = Offset.Zero,
                size = Size(width = maxFadePx, height = heightPx),
                blendMode = BlendMode.DstIn,
            )
        }
        if (fractions.right > EDGE_FADE_EPSILON) {
            val e = (1f - fractions.right).coerceIn(0f, 1f)
            val startX = widthPx - maxFadePx
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Black,
                    0.22f to Color.Black.copy(alpha = e + (1f - e) * 0.84f),
                    0.48f to Color.Black.copy(alpha = e + (1f - e) * 0.48f),
                    0.76f to Color.Black.copy(alpha = e + (1f - e) * 0.14f),
                    1.00f to Color.Black.copy(alpha = e),
                    startX = startX,
                    endX = widthPx,
                ),
                topLeft = Offset(x = startX, y = 0f),
                size = Size(width = maxFadePx, height = heightPx),
                blendMode = BlendMode.DstIn,
            )
        }
    }
