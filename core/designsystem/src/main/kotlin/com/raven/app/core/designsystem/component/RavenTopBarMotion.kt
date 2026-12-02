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
import com.raven.app.core.designsystem.theme.RavenMotion

/**
 * Resolves the effective frosted backdrop fraction (`0f..1f`) for [RavenTopBar].
 *
 * - When [frostedFraction] is `null`, falls back to legacy binary [frosted] (`1f` vs `0f`).
 * - When [frostedFraction] is provided, clamps finite values into `0f..1f` and treats non-finite
 *   values (`NaN` / `Infinity`) safely as `0f`.
 */
fun resolveTopBarFrostedFraction(
    frosted: Boolean,
    frostedFraction: Float?,
): Float = when {
    frostedFraction == null -> if (frosted) 1f else 0f
    !frostedFraction.isFinite() -> 0f
    else -> frostedFraction.coerceIn(0f, 1f)
}

/**
 * Resolves the effective ambient glow alpha (`0f..[RavenMotion.AMBIENT_GLOW_MAX_ALPHA]`) for
 * [RavenTopBar]. In continuous [frostedFraction] mode, scales smoothly with the frosted fraction
 * so transparent Hero overlays never double-stack ambient glow.
 */
fun resolveTopBarAmbientAlpha(
    ambientTintPresent: Boolean,
    ambientGlowAlpha: Float,
    frostedFraction: Float?,
    frosted: Boolean,
): Float {
    if (!ambientTintPresent) return 0f
    val clamped = RavenMotion.clampAmbientGlowAlpha(ambientGlowAlpha)
    if (clamped <= 0f) return 0f
    return if (frostedFraction == null) {
        clamped
    } else {
        clamped * resolveTopBarFrostedFraction(frosted = frosted, frostedFraction = frostedFraction)
    }
}

/**
 * Computes a continuous `0f..1f` top-bar chrome/frost fraction from scroll position.
 *
 * Returns `0f` at the top of item `0`, linearly ramps across `0..[thresholdPx]`, and saturates at
 * `1f` once scrolled past [thresholdPx] or past item `0`.
 */
fun computeScrollChromeFraction(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    thresholdPx: Float,
): Float {
    if (firstVisibleItemIndex < 0) return 0f
    if (!thresholdPx.isFinite() || thresholdPx <= 0f) {
        return if (firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0) 1f else 0f
    }
    if (firstVisibleItemIndex > 0) return 1f
    if (firstVisibleItemScrollOffset <= 0) return 0f
    return (firstVisibleItemScrollOffset.toFloat() / thresholdPx).coerceIn(0f, 1f)
}

/**
 * Remembers a [derivedStateOf] top-bar chrome/frost fraction (`0f..1f`) driven by [listState].
 */
@Composable
fun rememberRavenTopBarScrollFraction(
    listState: LazyListState,
    thresholdDp: Dp = 72.dp,
): State<Float> {
    val thresholdPx = with(LocalDensity.current) { thresholdDp.toPx() }
    return remember(listState, thresholdPx) {
        derivedStateOf {
            computeScrollChromeFraction(
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                thresholdPx = thresholdPx,
            )
        }
    }
}

/**
 * Remembers a [derivedStateOf] top-bar chrome/frost fraction (`0f..1f`) driven by [gridState].
 */
@Composable
fun rememberRavenTopBarScrollFraction(
    gridState: LazyStaggeredGridState,
    thresholdDp: Dp = 72.dp,
): State<Float> {
    val thresholdPx = with(LocalDensity.current) { thresholdDp.toPx() }
    return remember(gridState, thresholdPx) {
        derivedStateOf {
            computeScrollChromeFraction(
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                thresholdPx = thresholdPx,
            )
        }
    }
}
