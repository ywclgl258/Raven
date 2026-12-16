package com.raven.app.core.designsystem.component

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val COMPACT_ROW_MAX_WIDTH_DP: Float = 320f
private const val COMPACT_ROW_MIN_FONT_SCALE: Float = 1.5f
private const val BASE_VALUE_MAX_WIDTH_DP: Float = 148f
private const val MAX_VALUE_WIDTH_FRACTION: Float = 0.45f
private const val ESTIMATED_CHAR_WIDTH_DP: Float = 9.5f

@Immutable
internal data class RavenGroupedRowMetrics(
    val compact: Boolean,
    val horizontalPadding: Dp,
    val iconBadgeSize: Dp,
    val iconSize: Dp,
    val chevronSize: Dp,
    val maxValueWidth: Dp,
)

internal fun resolveGroupedRowValueMaxWidthDp(availableWidthDp: Float, fontScale: Float): Float =
    (BASE_VALUE_MAX_WIDTH_DP * fontScale.coerceAtLeast(1f))
        .coerceAtMost(availableWidthDp.coerceAtLeast(0f) * MAX_VALUE_WIDTH_FRACTION)

private const val TRAILING_RESERVE_DP: Float = 112f

internal fun shouldStackGroupedRowValue(
    value: String,
    availableWidthDp: Float,
    fontScale: Float,
    hasTrailingContent: Boolean = false,
): Boolean {
    if (value.isBlank()) return false
    val safeFontScale = fontScale.coerceAtLeast(1f)
    if (availableWidthDp <= COMPACT_ROW_MAX_WIDTH_DP && safeFontScale >= COMPACT_ROW_MIN_FONT_SCALE) {
        return true
    }
    if (hasTrailingContent && (availableWidthDp <= COMPACT_ROW_MAX_WIDTH_DP || safeFontScale >= 1.25f)) {
        return true
    }
    val maxWidthDp = resolveGroupedRowValueMaxWidthDp(availableWidthDp, safeFontScale)
    val effectiveMaxDp = if (hasTrailingContent) (maxWidthDp - TRAILING_RESERVE_DP).coerceAtLeast(0f) else maxWidthDp
    val estimatedWidthDp = value.length * ESTIMATED_CHAR_WIDTH_DP * safeFontScale
    return estimatedWidthDp > effectiveMaxDp
}

internal fun resolveGroupedRowMetrics(availableWidthDp: Float, fontScale: Float): RavenGroupedRowMetrics {
    val compact = availableWidthDp <= COMPACT_ROW_MAX_WIDTH_DP && fontScale >= COMPACT_ROW_MIN_FONT_SCALE
    return RavenGroupedRowMetrics(
        compact = compact,
        horizontalPadding = if (compact) 12.dp else 16.dp,
        iconBadgeSize = if (compact) 24.dp else 32.dp,
        iconSize = if (compact) 14.dp else 18.dp,
        chevronSize = if (compact) 16.dp else 20.dp,
        maxValueWidth = resolveGroupedRowValueMaxWidthDp(availableWidthDp, fontScale).dp,
    )
}
