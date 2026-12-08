package com.raven.app.core.designsystem.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.rememberRavenHeightClass
import kotlin.math.roundToInt

private const val LARGE_TITLE_FADE_OUT_END = 0.72f
private const val COLLAPSED_TITLE_FADE_IN_START = 0.45f
private const val COLLAPSED_TITLE_FADE_IN_SPAN = 0.50f
private const val LARGE_TITLE_SEMANTICS_HANDOFF_FRACTION = 0.5f

/**
 * Pure helper computing a `0f..1f` large-title collapse fraction from scroll state.
 *
 * - Returns `0f` at the top of item `0`.
 * - Linearly ramps across `0..[rangePx]` as item `0` scrolls off.
 * - Saturates at `1f` once scrolled past [rangePx] or past item `0`.
 */
fun computeLargeTitleCollapseFraction(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    rangePx: Float,
): Float {
    if (firstVisibleItemIndex < 0) return 0f
    if (!rangePx.isFinite() || rangePx <= 0f) {
        return if (firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0) 1f else 0f
    }
    if (firstVisibleItemIndex > 0) return 1f
    if (firstVisibleItemScrollOffset <= 0) return 0f
    return (firstVisibleItemScrollOffset.toFloat() / rangePx).coerceIn(0f, 1f)
}

/**
 * Computes the opacity (`1f -> 0f`) of [RavenLargeTitleHeader] as [collapseFraction] advances.
 * Fades out before the collapsed top-bar title reaches full opacity to avoid mid-scroll double text.
 */
fun computeLargeTitleHeaderAlpha(collapseFraction: Float): Float {
    val clamped = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    return (1f - clamped / LARGE_TITLE_FADE_OUT_END).coerceIn(0f, 1f)
}

/**
 * Computes the opacity (`0f -> 1f`) of the inline collapsed title inside [RavenTopBar] when paired
 * with [RavenLargeTitleHeader].
 */
fun computeCollapsedTopBarTitleAlpha(collapseFraction: Float): Float {
    val clamped = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    return ((clamped - COLLAPSED_TITLE_FADE_IN_START) / COLLAPSED_TITLE_FADE_IN_SPAN).coerceIn(0f, 1f)
}

/**
 * Determines whether the collapsed top-bar title owns heading semantics (`true` when
 * `collapseFraction >= 0.5f`) vs. [RavenLargeTitleHeader] (`false` when `< 0.5f`).
 *
 * Sharing one exact handoff threshold guarantees zero semantic gap and zero duplicate title
 * nodes across the entire `0f..1f` scroll range.
 */
fun shouldCollapsedTopBarOwnTitleSemantics(collapseFraction: Float): Boolean {
    val clamped = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    return clamped >= LARGE_TITLE_SEMANTICS_HANDOFF_FRACTION
}

/**
 * Computes the current pixel width of the right-anchored expanding search pill for [progress]
 * (`0f..1f`) between [collapsedWidthPx] (search button size) and [expandedWidthPx] (full slot).
 */
fun computeExpandingSearchWidthPx(
    progress: Float,
    collapsedWidthPx: Int,
    expandedWidthPx: Int,
): Int {
    val minWidth = collapsedWidthPx.coerceAtLeast(0)
    val maxWidth = expandedWidthPx.coerceAtLeast(minWidth)
    val clamped = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
    return (minWidth + ((maxWidth - minWidth) * clamped).roundToInt()).coerceIn(minWidth, maxWidth)
}

@Composable
private fun rememberEffectiveCollapseRangePx(collapseRangeDp: Dp): Float {
    val effective = if (rememberRavenHeightClass() == RavenHeightClass.SHORT) {
        minOf(collapseRangeDp, RAVEN_TOP_BAR_MIN_HEIGHT_SHORT)
    } else collapseRangeDp
    return with(LocalDensity.current) { effective.toPx() }
}

/** Remembers a [derivedStateOf] large-title collapse fraction (`0f..1f`) for a [LazyListState]. */
@Composable
fun rememberRavenLargeTitleCollapseFraction(
    listState: LazyListState,
    collapseRangeDp: Dp = 64.dp,
): State<Float> {
    val rangePx = rememberEffectiveCollapseRangePx(collapseRangeDp)
    return remember(listState, rangePx) {
        derivedStateOf {
            computeLargeTitleCollapseFraction(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, rangePx)
        }
    }
}

/** Remembers a [derivedStateOf] large-title collapse fraction (`0f..1f`) for a [LazyStaggeredGridState]. */
@Composable
fun rememberRavenLargeTitleCollapseFraction(
    gridState: LazyStaggeredGridState,
    collapseRangeDp: Dp = 64.dp,
): State<Float> {
    val rangePx = rememberEffectiveCollapseRangePx(collapseRangeDp)
    return remember(gridState, rangePx) {
        derivedStateOf {
            computeLargeTitleCollapseFraction(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset, rangePx)
        }
    }
}
