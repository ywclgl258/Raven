package com.raven.app.feature.reader

import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pixel-exact pane widths for a foldable Book Posture vertical separating hinge.
 */
internal data class BookPostureSplit(
    val leftPaneWidthDp: Dp,
    val hingeWidthDp: Dp,
    val rightPaneWidthDp: Dp,
)

internal fun computeBookPostureSplit(
    viewportWidthDp: Float,
    hingeLeftDp: Float,
    hingeRightDp: Float,
): BookPostureSplit? {
    if (!viewportWidthDp.isFinite() || viewportWidthDp <= 0f) return null
    val clampedLeft = hingeLeftDp.coerceIn(0f, viewportWidthDp)
    val clampedRight = hingeRightDp.coerceIn(clampedLeft, viewportWidthDp)
    val rightWidth = (viewportWidthDp - clampedRight).coerceAtLeast(0f)
    val hingeWidth = (clampedRight - clampedLeft).coerceAtLeast(0f)
    // Only split into dual book panes when both sides have meaningful display width.
    if (clampedLeft < 120f || rightWidth < 120f) return null
    return BookPostureSplit(
        leftPaneWidthDp = clampedLeft.dp,
        hingeWidthDp = hingeWidth.dp,
        rightPaneWidthDp = rightWidth.dp,
    )
}

/**
 * Observes `currentWindowAdaptiveInfo().windowPosture` and returns the vertical separating hinge
 * bounds when the device is in Foldable Book Posture, or `null` on standard flat displays.
 */
@Composable
internal fun rememberBookPostureSplit(viewportWidthPx: Int): BookPostureSplit? {
    val adaptiveInfo = currentWindowAdaptiveInfoV2()
    val density = LocalDensity.current
    val verticalHingeBounds: Rect? = adaptiveInfo.windowPosture.hingeList
        .firstOrNull { hinge ->
            hinge.isVertical && (hinge.isSeparating || hinge.isOccluding || hinge.bounds.width > 0f)
        }
        ?.bounds
    return remember(verticalHingeBounds, viewportWidthPx, density) {
        if (verticalHingeBounds == null || viewportWidthPx <= 0) {
            null
        } else {
            with(density) {
                computeBookPostureSplit(
                    viewportWidthDp = viewportWidthPx.toDp().value,
                    hingeLeftDp = verticalHingeBounds.left.toDp().value,
                    hingeRightDp = verticalHingeBounds.right.toDp().value,
                )
            }
        }
    }
}
