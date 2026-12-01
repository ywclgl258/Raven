package com.raven.app.feature.player

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.TimeBookmark

internal fun DrawScope.drawSkipRegions(
    durationMs: Long,
    skipRule: SeriesSkipRule?,
    colors: RavenExtendedColors,
    trackHeight: Float,
    topY: Float,
    corner: CornerRadius,
) {
    if (durationMs > 0L && skipRule != null) {
        if (skipRule.introEndMs > skipRule.introStartMs && skipRule.introEndMs < durationMs) {
            val sX = size.width * fractionOf(skipRule.introStartMs, durationMs)
            val eX = size.width * fractionOf(skipRule.introEndMs, durationMs)
            drawRoundRect(
                color = colors.inkPrimary.copy(alpha = 0.30f),
                topLeft = Offset(sX, topY),
                size = Size((eX - sX).coerceAtLeast(2.dp.toPx()), trackHeight),
                cornerRadius = corner,
            )
        }
        if (skipRule.outroStartMs > 0L && durationMs > skipRule.outroStartMs) {
            val oStart = (durationMs - skipRule.outroStartMs).coerceAtLeast(0L)
            val sX = size.width * fractionOf(oStart, durationMs)
            drawRoundRect(
                color = colors.inkPrimary.copy(alpha = 0.25f),
                topLeft = Offset(sX, topY),
                size = Size((size.width - sX).coerceAtLeast(2.dp.toPx()), trackHeight),
                cornerRadius = corner,
            )
        }
    }
}

internal fun DrawScope.drawLoopRange(
    durationMs: Long,
    loopRange: VideoLoopRange,
    colors: RavenExtendedColors,
    trackHeight: Float,
    centerY: Float,
    topY: Float,
    corner: CornerRadius,
) {
    if (durationMs > 0L && loopRange.hasStart) {
        val startFrac = (loopRange.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        val startX = size.width * startFrac
        if (loopRange.isActive) {
            val endFrac = (loopRange.endMs.toFloat() / durationMs.toFloat()).coerceIn(startFrac, 1f)
            val endX = size.width * endFrac
            drawRoundRect(
                color = colors.warning.copy(alpha = 0.85f),
                topLeft = Offset(startX, topY - 1.dp.toPx()),
                size = Size((endX - startX).coerceAtLeast(2.dp.toPx()), trackHeight + 2.dp.toPx()),
                cornerRadius = corner,
            )
            drawLine(
                color = colors.warning,
                start = Offset(endX, centerY - 7.dp.toPx()),
                end = Offset(endX, centerY + 7.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
            )
        }
        drawLine(
            color = colors.warning,
            start = Offset(startX, centerY - 7.dp.toPx()),
            end = Offset(startX, centerY + 7.dp.toPx()),
            strokeWidth = 2.dp.toPx(),
        )
    }
}

internal fun DrawScope.drawBookmarks(
    durationMs: Long,
    timeBookmarks: List<TimeBookmark>,
    colors: RavenExtendedColors,
    centerY: Float,
) {
    if (durationMs > 0L && timeBookmarks.isNotEmpty()) {
        val dotRadius = 2.4.dp.toPx()
        val ringRadius = 3.6.dp.toPx()
        for (bm in timeBookmarks) {
            if (bm.positionMs in 0L..durationMs) {
                val bmX = size.width * (bm.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                val isSegment = bm.endPositionMs != null
                drawCircle(
                    color = colors.canvas.copy(alpha = 0.72f),
                    radius = ringRadius,
                    center = Offset(bmX, centerY),
                )
                drawCircle(
                    color = if (isSegment) colors.crimson else colors.inkPrimary.copy(alpha = 0.92f),
                    radius = dotRadius,
                    center = Offset(bmX, centerY),
                )
            }
        }
    }
}
