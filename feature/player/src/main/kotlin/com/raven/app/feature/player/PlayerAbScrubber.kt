package com.raven.app.feature.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.media.playback.VideoLoopRange
import com.raven.app.core.model.TimeBookmark

/**
 * Custom cinema scrubber rendering buffered track, Raven Crimson played progress, active thumb,
 * and A-B loop range span + A/B markers.
 */
@Composable
internal fun PlayerAbScrubber(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
    loopRange: VideoLoopRange,
    onScrubStart: (Long) -> Unit,
    onScrubMove: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
    modifier: Modifier = Modifier,
    timeBookmarks: List<TimeBookmark> = emptyList(),
    isScrubbing: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val durationState by rememberUpdatedState(durationMs)
    val startCb by rememberUpdatedState(onScrubStart)
    val moveCb by rememberUpdatedState(onScrubMove)
    val endCb by rememberUpdatedState(onScrubEnd)
    val scrubScaleState = animateFloatAsState(
        targetValue = if (isScrubbing) 1f else 0f,
        animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
        label = "playerScrubberExpand",
    )

    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val playedFraction = fractionOf(positionMs, durationMs)
    val bufferedFraction = fractionOf(bufferedPositionMs, durationMs)

    Box(
        modifier = modifier
            .height(28.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .testTag(PlayerTestTags.PLAYER_SCRUBBER)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val dur = durationState
                    if (dur <= 0L) return@detectTapGestures
                    val frac = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                    val target = (dur * frac).toLong()
                    startCb(target)
                    endCb(target)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val dur = durationState
                        if (dur <= 0L) return@detectHorizontalDragGestures
                        dragFraction = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                        startCb((dur * dragFraction).toLong())
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        val dur = durationState
                        if (dur <= 0L) return@detectHorizontalDragGestures
                        change.consume()
                        dragFraction = (dragFraction + dragAmount / trackWidthPx).coerceIn(0f, 1f)
                        moveCb((dur * dragFraction).toLong())
                    },
                    onDragEnd = {
                        val dur = durationState
                        if (dur > 0L) endCb((dur * dragFraction).toLong())
                    },
                    onDragCancel = {
                        val dur = durationState
                        if (dur > 0L) endCb((dur * dragFraction).toLong())
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp),
        ) {
            val expandT = scrubScaleState.value.coerceIn(0f, 1.3f)
            val trackHeight = (3.5.dp + 2.dp * expandT).toPx()
            val thumbRadius = (6.dp + 2.5.dp * expandT).toPx()
            val centerY = size.height / 2f
            val topY = centerY - trackHeight / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            // Base track
            drawRoundRect(
                color = colors.surface3.copy(alpha = 0.85f),
                topLeft = Offset(0f, topY),
                size = Size(size.width, trackHeight),
                cornerRadius = corner,
            )

            // Buffered track
            if (bufferedFraction > 0f) {
                drawRoundRect(
                    color = colors.inkSecondary.copy(alpha = 0.40f),
                    topLeft = Offset(0f, topY),
                    size = Size(size.width * bufferedFraction, trackHeight),
                    cornerRadius = corner,
                )
            }

            // Played progress track (Raven Crimson)
            if (playedFraction > 0f) {
                drawRoundRect(
                    color = colors.crimson,
                    topLeft = Offset(0f, topY),
                    size = Size(size.width * playedFraction, trackHeight),
                    cornerRadius = corner,
                )
            }

            // A-B loop range & markers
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
                    // B marker pin
                    drawLine(
                        color = colors.warning,
                        start = Offset(endX, centerY - 7.dp.toPx()),
                        end = Offset(endX, centerY + 7.dp.toPx()),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
                // A marker pin
                drawLine(
                    color = colors.warning,
                    start = Offset(startX, centerY - 7.dp.toPx()),
                    end = Offset(startX, centerY + 7.dp.toPx()),
                    strokeWidth = 2.dp.toPx(),
                )
            }

            // TimeBookmark tick markers
            if (durationMs > 0L && timeBookmarks.isNotEmpty()) {
                val tickHalf = 4.5.dp.toPx()
                val tickWidth = 2.dp.toPx()
                for (bm in timeBookmarks) {
                    if (bm.positionMs in 0L..durationMs) {
                        val bmX = size.width * (bm.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        drawLine(
                            color = colors.inkPrimary.copy(alpha = 0.85f),
                            start = Offset(bmX, centerY - tickHalf),
                            end = Offset(bmX, centerY + tickHalf),
                            strokeWidth = tickWidth,
                        )
                    }
                }
            }

            // Scrubber thumb
            val thumbX = (size.width * playedFraction).coerceIn(thumbRadius, (size.width - thumbRadius).coerceAtLeast(thumbRadius))
            drawCircle(
                color = colors.inkPrimary,
                radius = thumbRadius,
                center = Offset(thumbX, centerY),
            )
            drawCircle(
                color = colors.crimson,
                radius = (thumbRadius * 0.42f).coerceAtLeast(2.5.dp.toPx()),
                center = Offset(thumbX, centerY),
            )
        }
    }
}

private fun fractionOf(valueMs: Long, durationMs: Long): Float =
    if (durationMs > 0L) (valueMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

