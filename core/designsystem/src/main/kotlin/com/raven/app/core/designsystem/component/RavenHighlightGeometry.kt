package com.raven.app.core.designsystem.component

import androidx.compose.runtime.Immutable
import kotlin.math.abs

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
